package chc.server;

import chc.advice.AdviceWriter;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/**
 * Local HTTP intake API: submit a source, run the audit, fetch the artifacts. Binds 127.0.0.1 only,
 * accepts JSON POSTs only, and runs jobs one at a time on a worker with a 64 MB stack. A cancelled
 * or timed-out analysis that ignores interrupts still counts as running: the next job waits for it.
 *
 * <p>Every request must carry the access token in the {@code X-Chc-Token} header, except the CORS
 * preflight (OPTIONS), which is answered without a token only when a CORS origin is configured.
 * This protects the API from other local users and from other local processes; it is not a
 * multi-user access control.
 *
 * <p>The panel's Vite dev/preview proxy injects this token on every forwarded request, so anyone
 * who can reach that proxy can use the API as the panel does. It is trusted only on a single-user
 * machine; do not expose the dev or preview server to other users or networks.
 */
public final class ChcServer {

  private static final int MAX_BODY_BYTES = 64 * 1024;
  private static final long ANALYSIS_STACK_BYTES = 64L * 1024 * 1024;
  private static final String JSON_TYPE = "application/json; charset=utf-8";
  private static final String NDJSON_TYPE = "application/x-ndjson";
  static final String TOKEN_HEADER = "X-Chc-Token";
  private static final int TOKEN_BYTES = 32;
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Set<String> ALLOWED_HOSTS = Set.of("127.0.0.1", "localhost", "[::1]");
  private static final int MAX_ACTIVE_JOBS = 20;
  private static final Set<JobStatus> ACTIVE = Set.of(JobStatus.QUEUED, JobStatus.CLONING, JobStatus.ANALYZING);

  private static final Map<String, Artifact> ARTIFACTS =
      Map.of(
          "audit", new Artifact("audit.json", "application/json"),
          "report", new Artifact("report.json", "application/json"),
          "ranking", new Artifact("ranking.json", "application/json"),
          "graph", new Artifact("graph.jsonl", NDJSON_TYPE),
          "methods", new Artifact("methods.jsonl", NDJSON_TYPE),
          "advice", new Artifact("advice.json", "application/json"));

  private record Artifact(String file, String contentType) {}

  private static final class HttpError extends RuntimeException {
    private final int status;

    HttpError(int status, String message) {
      super(message);
      this.status = status;
    }
  }

  private final int requestedPort;
  private final Path dataDir;
  private final String corsOrigin;
  private final AnalysisRunner runner;
  private final Duration analysisTimeout;
  private final int maxFinishedJobs;
  private final String token;
  private final Map<String, Job> jobs = new ConcurrentHashMap<>();
  /** One lock per job so advice generation for one job does not block the others. */
  private final Map<String, Object> adviceLocks = new ConcurrentHashMap<>();
  /** Jobs whose advice generation failed; they answer 404 without trying again. */
  private final Set<String> adviceFailed = ConcurrentHashMap.newKeySet();
  private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> thread("chc-analysis", task));
  private final ObjectMapper json =
      new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private HttpServer http;
  /** The most recent analysis thread; the next job waits for it so at most one audit runs. */
  private volatile Thread lastRun;

  /**
   * Analysis timeout 30 minutes, newest 100 finished jobs kept.
   *
   * @param port listen port on 127.0.0.1; 0 picks an ephemeral port
   * @param corsOrigin the one origin allowed by CORS, or null for no CORS headers
   */
  public ChcServer(int port, Path dataDir, String corsOrigin, AnalysisRunner runner) {
    this(port, dataDir, corsOrigin, runner, Duration.ofMinutes(30), 100, null);
  }

  /**
   * @param analysisTimeout how long one analysis may run before it is interrupted and its job FAILED
   * @param maxFinishedJobs finished jobs kept in memory; the oldest beyond this are pruned with their output
   */
  public ChcServer(
      int port,
      Path dataDir,
      String corsOrigin,
      AnalysisRunner runner,
      Duration analysisTimeout,
      int maxFinishedJobs) {
    this(port, dataDir, corsOrigin, runner, analysisTimeout, maxFinishedJobs, null);
  }

  /**
   * @param token the access token every request must present; null generates a fresh random one
   *     (read it with {@link #token()} and show it to the user)
   */
  public ChcServer(
      int port,
      Path dataDir,
      String corsOrigin,
      AnalysisRunner runner,
      Duration analysisTimeout,
      int maxFinishedJobs,
      String token) {
    if (token != null && token.isBlank()) {
      throw new IllegalArgumentException("token must not be blank");
    }
    this.requestedPort = port;
    this.dataDir = dataDir;
    this.corsOrigin = corsOrigin;
    this.runner = runner;
    this.analysisTimeout = analysisTimeout;
    this.maxFinishedJobs = maxFinishedJobs;
    this.token = token == null ? newToken() : token;
  }

  /** A fresh access token: 32 random bytes, URL-safe base64 without padding. */
  static String newToken() {
    byte[] bytes = new byte[TOKEN_BYTES];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /** The access token every request must send in the {@code X-Chc-Token} header. */
  public String token() {
    return token;
  }

  public void start() throws IOException {
    // Only a directory this call creates gets owner-only mode; an existing --data-dir (even one
    // that is shared, such as the home directory) keeps its permissions.
    boolean created = !Files.exists(dataDir);
    Files.createDirectories(dataDir);
    if (created) {
      try {
        Files.setPosixFilePermissions(dataDir, PosixFilePermissions.fromString("rwx------"));
      } catch (UnsupportedOperationException notPosix) {
        // non-POSIX filesystem: no owner-only mode to apply
      }
    }
    http =
        HttpServer.create(
            new InetSocketAddress(InetAddress.getByName("127.0.0.1"), requestedPort), 0);
    // Virtual threads so one slow client cannot stall the other requests.
    http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    http.createContext("/", this::handle);
    http.start();
  }

  public InetSocketAddress address() {
    return http.getAddress();
  }

  public int port() {
    return http.getAddress().getPort();
  }

  public void stop() {
    if (http != null) {
      http.stop(0);
    }
    worker.shutdownNow();
  }

  /** DNS-rebinding guard: only loopback host names, port ignored. A missing Host is refused. */
  static boolean allowedHost(String hostHeader) {
    if (hostHeader == null || hostHeader.isBlank()) {
      return false;
    }
    String name;
    if (hostHeader.startsWith("[")) {
      int end = hostHeader.indexOf(']');
      if (end < 0) {
        return false;
      }
      name = hostHeader.substring(0, end + 1);
    } else {
      int colon = hostHeader.indexOf(':');
      name = colon < 0 ? hostHeader : hostHeader.substring(0, colon);
    }
    return ALLOWED_HOSTS.contains(name.toLowerCase(Locale.ROOT));
  }

  private static Thread thread(String name, Runnable task) {
    Thread thread = new Thread(null, task, name, ANALYSIS_STACK_BYTES);
    thread.setDaemon(true);
    return thread;
  }

  /** Constant-time check of the access token. Preflight OPTIONS carries no token and no data. */
  private boolean tokenMatches(HttpExchange ex) {
    String presented = ex.getRequestHeaders().getFirst(TOKEN_HEADER);
    return presented != null
        && MessageDigest.isEqual(
            presented.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
  }

  private void handle(HttpExchange ex) {
    try {
      if (!allowedHost(ex.getRequestHeaders().getFirst("Host"))) {
        throw new HttpError(403, "forbidden host");
      }
      boolean preflight = corsOrigin != null && "OPTIONS".equals(ex.getRequestMethod());
      if (corsOrigin != null) {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", corsOrigin);
        if (preflight) {
          ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
          ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, " + TOKEN_HEADER);
          ex.sendResponseHeaders(204, -1);
          return;
        }
      }
      if (!preflight && !tokenMatches(ex)) {
        throw new HttpError(401, "missing or invalid " + TOKEN_HEADER + " header");
      }
      route(ex);
    } catch (HttpError e) {
      reply(ex, e.status, Map.of("error", e.getMessage()));
    } catch (Throwable e) {
      // reply() quietly does nothing if the response has already started
      reply(ex, 500, Map.of("error", "internal error"));
    } finally {
      ex.close();
    }
  }

  private void route(HttpExchange ex) throws IOException {
    String[] parts = ex.getRequestURI().getRawPath().split("/");
    if (parts.length < 3 || parts.length > 5 || !"api".equals(parts[1]) || !"jobs".equals(parts[2])) {
      throw new HttpError(404, "no such route");
    }
    String method = ex.getRequestMethod();
    if (parts.length == 3) {
      if ("GET".equals(method)) {
        listJobs(ex);
      } else if ("POST".equals(method)) {
        createJob(ex);
      } else {
        throw new HttpError(405, "method not allowed");
      }
      return;
    }
    if (parts.length == 4) {
      requireGet(method);
      reply(ex, 200, summary(find(parts[3])));
    } else if ("cancel".equals(parts[4])) {
      if (!"POST".equals(method)) {
        throw new HttpError(405, "method not allowed");
      }
      cancelJob(ex, parts[3]);
    } else {
      requireGet(method);
      getArtifact(ex, parts[3], parts[4]);
    }
  }

  private static void requireJsonContentType(HttpExchange ex) {
    String contentType = ex.getRequestHeaders().getFirst("Content-Type");
    if (contentType == null
        || !"application/json".equals(contentType.split(";")[0].trim().toLowerCase(Locale.ROOT))) {
      throw new HttpError(415, "Content-Type must be application/json");
    }
  }

  private void createJob(HttpExchange ex) throws IOException {
    requireJsonContentType(ex);
    byte[] body = ex.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
    if (body.length > MAX_BODY_BYTES) {
      throw new HttpError(413, "request body too large");
    }
    JsonNode node;
    try {
      node = json.readTree(body);
    } catch (IOException e) {
      throw new HttpError(400, "body must be valid JSON");
    }
    if (node == null || !node.isObject()) {
      throw new HttpError(400, "source is required");
    }
    for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
      if (!"source".equals(names.next())) {
        throw new HttpError(400, "body may only contain source");
      }
    }
    JsonNode source = node.get("source");
    if (source == null || !source.isTextual() || source.asText().isBlank()) {
      throw new HttpError(400, "source is required");
    }
    SourceResolver.Resolved resolved;
    try {
      resolved = SourceResolver.parse(source.asText());
    } catch (IllegalArgumentException e) {
      throw new HttpError(400, e.getMessage());
    }
    String id = UUID.randomUUID().toString();
    Job job =
        new Job(
            id,
            source.asText(),
            resolved.localDir(),
            resolved.gitUrl(),
            dataDir.resolve("jobs").resolve(id));
    synchronized (jobs) {
      long active = jobs.values().stream().filter(j -> ACTIVE.contains(j.status())).count();
      if (active >= MAX_ACTIVE_JOBS) {
        throw new HttpError(429, "too many queued jobs");
      }
      jobs.put(id, job);
      pruneFinished();
    }
    worker.execute(
        () -> {
          try {
            execute(job);
          } finally {
            synchronized (jobs) {
              pruneFinished();
            }
          }
        });
    reply(ex, 202, Map.of("id", id, "status", JobStatus.QUEUED.name()));
  }

  private void listJobs(HttpExchange ex) {
    List<Map<String, Object>> list =
        jobs.values().stream()
            .sorted(Comparator.comparing(Job::createdAt, Comparator.reverseOrder()))
            .map(this::summary)
            .toList();
    reply(ex, 200, list);
  }

  /** Moves a non-terminal job to CANCELLED and interrupts its analysis if one is running. */
  private void cancelJob(HttpExchange ex, String id) {
    requireJsonContentType(ex); // the body is not read
    Job job = find(id);
    if (!job.finish(JobStatus.CANCELLED, "cancelled")) {
      throw new HttpError(409, "job is " + job.status().name() + ", not cancellable");
    }
    Future<?> analysis = job.analysis();
    if (analysis != null) {
      analysis.cancel(true);
    }
    reply(ex, 200, summary(job));
  }

  /**
   * Drops the oldest finished jobs beyond {@code maxFinishedJobs} and deletes their output dirs.
   * Active jobs are never pruned. Caller holds the {@code jobs} lock.
   */
  private void pruneFinished() {
    List<Job> finished =
        jobs.values().stream()
            .filter(j -> Job.isTerminal(j.status()))
            .sorted(Comparator.comparing(Job::finishedAt).thenComparing(Job::createdAt))
            .toList();
    int excess = finished.size() - maxFinishedJobs;
    for (int i = 0; i < excess; i++) {
      Job job = finished.get(i);
      deleteTree(job.outDir());
      jobs.remove(job.id());
      adviceLocks.remove(job.id());
      adviceFailed.remove(job.id());
    }
  }

  private static void deleteTree(Path dir) {
    try (Stream<Path> paths = Files.walk(dir)) {
      paths.sorted(Comparator.reverseOrder()).forEach(p -> {
        try {
          Files.delete(p);
        } catch (IOException e) {
          // best effort: a leftover directory is harmless
        }
      });
    } catch (IOException e) {
      // best effort: the directory may never have been created
    }
  }

  private void getArtifact(HttpExchange ex, String id, String name) throws IOException {
    Job job = find(id);
    Artifact artifact = ARTIFACTS.get(name);
    if (artifact == null) {
      throw new HttpError(404, "unknown artifact");
    }
    if (job.status() != JobStatus.DONE) {
      throw new HttpError(409, "job is " + job.status().name() + ", not DONE");
    }
    Path file = "advice".equals(name) ? adviceFile(job) : job.outDir().resolve(artifact.file());
    if (file == null || !Files.isRegularFile(file)) {
      throw new HttpError(404, "artifact not produced");
    }
    ex.getResponseHeaders().set("Content-Type", artifact.contentType());
    ex.sendResponseHeaders(200, Files.size(file));
    try (InputStream in = Files.newInputStream(file);
        OutputStream out = ex.getResponseBody()) {
      in.transferTo(out);
    }
  }

  /**
   * The advice.json of a finished job. Jobs that ran before advice existed get it generated here;
   * returns null when the audit output is missing or generation fails (a failure is remembered, so
   * repeat requests do not regenerate).
   */
  private Path adviceFile(Job job) {
    Path dir = job.outDir();
    Path advice = dir.resolve("advice.json");
    if (Files.isRegularFile(advice)) {
      return advice;
    }
    if (adviceFailed.contains(job.id())
        || !Files.isRegularFile(dir.resolve("audit.json"))
        || !Files.isRegularFile(dir.resolve("graph.jsonl"))) {
      return null;
    }
    synchronized (adviceLocks.computeIfAbsent(job.id(), k -> new Object())) {
      // another request may have generated it while this one waited for the lock
      if (!Files.isRegularFile(advice)) {
        try {
          AdviceWriter.writeAtomically(dir);
        } catch (IOException | RuntimeException e) {
          adviceFailed.add(job.id());
          System.err.println("advice not generated for job " + job.id() + ": " + describe(e));
          return null;
        }
      }
    }
    return advice;
  }

  private Job find(String id) {
    Job job = jobs.get(id);
    if (job == null) {
      throw new HttpError(404, "unknown job");
    }
    return job;
  }

  private static void requireGet(String method) {
    if (!"GET".equals(method)) {
      throw new HttpError(405, "method not allowed");
    }
  }

  private Map<String, Object> summary(Job job) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", job.id());
    m.put("source", job.source());
    m.put("status", job.status().name());
    m.put("error", job.error());
    m.put("createdAt", job.createdAt().toString());
    Instant finished = job.finishedAt();
    m.put("finishedAt", finished == null ? null : finished.toString());
    return m;
  }

  private void execute(Job job) {
    if (Job.isTerminal(job.status())) {
      return; // cancelled while queued
    }
    Thread previous = lastRun;
    if (previous != null && previous.isAlive()) {
      // An earlier analysis ignored its interrupt: wait until it ends so only one audit runs.
      try {
        previous.join();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt(); // server stopping
        return;
      }
      if (Job.isTerminal(job.status())) {
        return; // cancelled while waiting
      }
    }
    Path sourceDir = job.localDir();
    if (job.gitUrl() != null) {
      job.setStatus(JobStatus.CLONING);
      try {
        sourceDir = SourceResolver.cloneOrFetch(job.gitUrl(), dataDir);
      } catch (Exception e) {
        job.finish(JobStatus.FAILED, "clone failed: " + describe(e));
        return;
      }
      if (Job.isTerminal(job.status())) {
        return; // cancelled while cloning
      }
    }
    job.setStatus(JobStatus.ANALYZING);
    Path source = sourceDir;
    Path out = job.outDir();
    FutureTask<Integer> run =
        new FutureTask<>(
            () -> {
              Files.createDirectories(out);
              return runner.run(source, out);
            });
    job.setAnalysis(run);
    if (Job.isTerminal(job.status())) {
      run.cancel(true); // cancelled between the status change and the future being visible
      return;
    }
    // The analysis gets its own thread so this worker can give up on it after the timeout or a cancel.
    Thread runThread = thread("chc-analysis-run", run);
    lastRun = runThread;
    runThread.start();
    try {
      int exitCode = run.get(analysisTimeout.toNanos(), TimeUnit.NANOSECONDS);
      if (exitCode == 0) {
        job.finish(JobStatus.DONE, null);
      } else {
        job.finish(JobStatus.FAILED, "analysis exited with code " + exitCode);
      }
    } catch (TimeoutException e) {
      // The analysis code is not interruptible in practice: it may keep running on its thread
      // after this, and its output is discarded.
      run.cancel(true);
      job.finish(JobStatus.FAILED, "analysis timed out after " + analysisTimeout.toSeconds() + "s");
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      job.finish(JobStatus.FAILED, "analysis failed: " + describe(cause));
    } catch (CancellationException e) {
      // cancelled through the API: the job is already CANCELLED
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt(); // server stopping
    }
  }

  /** Class name plus message, so a job error says what went wrong (this is a local tool: paths stay). */
  private static String describe(Throwable t) {
    return t.getMessage() == null ? t.getClass().getSimpleName() : t.getClass().getSimpleName() + ": " + t.getMessage();
  }

  private void reply(HttpExchange ex, int status, Object body) {
    try {
      byte[] bytes = json.writeValueAsBytes(body);
      ex.getResponseHeaders().set("Content-Type", JSON_TYPE);
      ex.sendResponseHeaders(status, bytes.length);
      try (OutputStream out = ex.getResponseBody()) {
        out.write(bytes);
      }
    } catch (IOException e) {
      // client went away or headers were already sent; nothing more to do
    }
  }
}
