package chc.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chc.fixture.AdviceFixture;
import chc.fixture.FixtureRepoBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChcServerTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final AnalysisRunner WRITES_STUBS =
      (source, out) -> {
        Files.createDirectories(out);
        Files.writeString(out.resolve("audit.json"), "{\"stub\":\"audit\"}");
        Files.writeString(out.resolve("report.json"), "{\"stub\":\"report\"}");
        Files.writeString(out.resolve("ranking.json"), "{\"stub\":\"ranking\"}");
        Files.writeString(out.resolve("graph.jsonl"), "{\"g\":1}\n");
        Files.writeString(out.resolve("methods.jsonl"), "{\"m\":1}\n");
        return 0;
      };

  @TempDir Path tmp;
  private final HttpClient client = HttpClient.newHttpClient();
  private ChcServer server;
  private String base;
  private Path sourceDir;

  @BeforeEach
  void setUp() throws IOException {
    sourceDir = Files.createDirectories(tmp.resolve("source"));
  }

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop();
    }
  }

  private void start(String corsOrigin, AnalysisRunner runner) throws IOException {
    server = new ChcServer(0, tmp.resolve("data"), corsOrigin, runner);
    server.start();
    base = "http://127.0.0.1:" + server.port();
  }

  private void startWith(AnalysisRunner runner, Duration analysisTimeout, int maxFinished)
      throws IOException {
    server = new ChcServer(0, tmp.resolve("data"), null, runner, analysisTimeout, maxFinished);
    server.start();
    base = "http://127.0.0.1:" + server.port();
  }

  private HttpResponse<String> postCancel(String id) throws Exception {
    return send(
        request(base + "/api/jobs/" + id + "/cancel")
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.noBody())
            .build());
  }

  private String statusOf(String id) throws Exception {
    return JSON.readTree(get("/api/jobs/" + id).body()).get("status").asText();
  }

  /** Blocks ignoring interrupts, like an analysis that does not honour Thread.interrupt(). */
  private static void awaitIgnoringInterrupts(CountDownLatch latch) {
    while (true) {
      try {
        latch.await();
        return;
      } catch (InterruptedException ignored) {
        // keep waiting
      }
    }
  }

  /** A request that carries the server's access token, as the panel's proxy does. */
  private HttpRequest.Builder request(String url) {
    return HttpRequest.newBuilder(URI.create(url)).header(ChcServer.TOKEN_HEADER, server.token());
  }

  private HttpResponse<String> send(HttpRequest request) throws Exception {
    return client.send(request, BodyHandlers.ofString());
  }

  private HttpResponse<String> get(String path) throws Exception {
    return send(request(base + path).GET().build());
  }

  private HttpResponse<String> postJob(String body, String contentType) throws Exception {
    HttpRequest.Builder builder =
        request(base + "/api/jobs").POST(BodyPublishers.ofString(body));
    if (contentType != null) {
      builder.header("Content-Type", contentType);
    }
    return send(builder.build());
  }

  private String submit(String source) throws Exception {
    HttpResponse<String> response =
        postJob(JSON.writeValueAsString(Map.of("source", source)), "application/json");
    assertThat(response.statusCode()).isEqualTo(202);
    return JSON.readTree(response.body()).get("id").asText();
  }

  private JsonNode awaitTerminal(String id) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (true) {
      JsonNode job = JSON.readTree(get("/api/jobs/" + id).body());
      String status = job.get("status").asText();
      if (status.equals("DONE") || status.equals("FAILED") || status.equals("CANCELLED")) {
        return job;
      }
      assertThat(System.nanoTime()).isLessThan(deadline);
      Thread.sleep(20);
    }
  }

  private void awaitStatus(String id, String status) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (!JSON.readTree(get("/api/jobs/" + id).body()).get("status").asText().equals(status)) {
      assertThat(System.nanoTime()).isLessThan(deadline);
      Thread.sleep(20);
    }
  }

  private void awaitStatusCode(String path, int code) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (get(path).statusCode() != code) {
      assertThat(System.nanoTime()).isLessThan(deadline);
      Thread.sleep(20);
    }
  }

  @Test
  void submitPollAndFetchEveryArtifact() throws Exception {
    start(null, WRITES_STUBS);
    String first = submit(sourceDir.toString());
    JsonNode job = awaitTerminal(first);
    assertThat(job.get("status").asText()).isEqualTo("DONE");
    assertThat(job.get("error").isNull()).isTrue();
    assertThat(job.get("source").asText()).isEqualTo(sourceDir.toString());
    assertThat(Instant.parse(job.get("createdAt").asText())).isNotNull();
    assertThat(Instant.parse(job.get("finishedAt").asText())).isNotNull();

    HttpResponse<String> audit = get("/api/jobs/" + first + "/audit");
    assertThat(audit.statusCode()).isEqualTo(200);
    assertThat(audit.headers().firstValue("Content-Type")).hasValue("application/json");
    assertThat(audit.body()).isEqualTo("{\"stub\":\"audit\"}");
    assertThat(get("/api/jobs/" + first + "/report").body()).isEqualTo("{\"stub\":\"report\"}");
    assertThat(get("/api/jobs/" + first + "/ranking").body()).isEqualTo("{\"stub\":\"ranking\"}");
    HttpResponse<String> graph = get("/api/jobs/" + first + "/graph");
    assertThat(graph.headers().firstValue("Content-Type")).hasValue("application/x-ndjson");
    assertThat(graph.body()).isEqualTo("{\"g\":1}\n");
    HttpResponse<String> methods = get("/api/jobs/" + first + "/methods");
    assertThat(methods.headers().firstValue("Content-Type")).hasValue("application/x-ndjson");
    assertThat(methods.body()).isEqualTo("{\"m\":1}\n");

    String second = submit(sourceDir.toString());
    awaitTerminal(second);
    JsonNode list = JSON.readTree(get("/api/jobs").body());
    assertThat(list.get(0).get("id").asText()).isEqualTo(second);
    assertThat(list.get(1).get("id").asText()).isEqualTo(first);
  }

  @Test
  void adviceIsGeneratedOnDemandForAJobThatFinishedWithoutIt() throws Exception {
    start(
        null,
        (source, out) -> {
          AdviceFixture.writeAuditDir(out);
          return 0;
        });
    String id = submit(sourceDir.toString());
    assertThat(awaitTerminal(id).get("status").asText()).isEqualTo("DONE");

    HttpResponse<String> advice = get("/api/jobs/" + id + "/advice");
    assertThat(advice.statusCode()).isEqualTo(200);
    assertThat(advice.headers().firstValue("Content-Type")).hasValue("application/json");
    assertThat(JSON.readTree(advice.body()).get("cards").isArray()).isTrue();
  }

  @Test
  void unknownArtifactIsNotFound() throws Exception {
    start(null, WRITES_STUBS);
    String id = submit(sourceDir.toString());
    awaitTerminal(id);
    assertThat(get("/api/jobs/" + id + "/nope").statusCode()).isEqualTo(404);
  }

  @Test
  void adviceIsNotFoundWithoutAuditOutput() throws Exception {
    start(
        null,
        (source, out) -> {
          Files.createDirectories(out);
          Files.writeString(out.resolve("graph.jsonl"), "{\"g\":1}\n");
          return 0;
        });
    String id = submit(sourceDir.toString());
    assertThat(awaitTerminal(id).get("status").asText()).isEqualTo("DONE");
    assertThat(get("/api/jobs/" + id + "/advice").statusCode()).isEqualTo(404);
  }

  @Test
  void aFailedAdviceGenerationIsRememberedAndNotRetried() throws Exception {
    java.util.concurrent.atomic.AtomicReference<java.nio.file.Path> outDir =
        new java.util.concurrent.atomic.AtomicReference<>();
    start(
        null,
        (source, out) -> {
          Files.createDirectories(out);
          Files.writeString(out.resolve("audit.json"), "not json");
          Files.writeString(out.resolve("graph.jsonl"), "");
          outDir.set(out);
          return 0;
        });
    String id = submit(sourceDir.toString());
    assertThat(awaitTerminal(id).get("status").asText()).isEqualTo("DONE");
    assertThat(get("/api/jobs/" + id + "/advice").statusCode()).isEqualTo(404);

    // A now-valid audit is not picked up: the failure is remembered for this job.
    AdviceFixture.writeAuditDir(outDir.get());
    assertThat(get("/api/jobs/" + id + "/advice").statusCode()).isEqualTo(404);
  }

  @Test
  void rejectsRequestsWithoutJsonContentType() throws Exception {
    start(null, WRITES_STUBS);
    String body = JSON.writeValueAsString(Map.of("source", sourceDir.toString()));
    assertThat(postJob(body, "text/plain").statusCode()).isEqualTo(415);
    assertThat(postJob(body, null).statusCode()).isEqualTo(415);
  }

  @Test
  void rejectsMissingEmptyAndUnsafeSources() throws Exception {
    start(null, WRITES_STUBS);
    assertThat(postJob("{}", "application/json").statusCode()).isEqualTo(400);
    assertThat(postJob("{\"source\":\"\"}", "application/json").statusCode()).isEqualTo(400);
    assertThat(postJob("{\"source\":\"   \"}", "application/json").statusCode()).isEqualTo(400);
    assertThat(postJob("not json", "application/json").statusCode()).isEqualTo(400);
    List<String> unsafe =
        List.of(
            "--upload-pack=touch /tmp/x",
            "-rf",
            "https://example.com/a b",
            "https://example.com/a\nb",
            "ftp://example.com/repo",
            "not-a-dir-or-url",
            "https://user:secret@example.com/repo.git",
            "ssh://git@github.com/x/y.git",
            "git@github.com:x/y.git",
            "https://token@github.com/o/r.git",
            "https://u%3Ap@host/x.git",
            ".",
            "../x");
    for (String source : unsafe) {
      HttpResponse<String> response =
          postJob(JSON.writeValueAsString(Map.of("source", source)), "application/json");
      assertThat(response.statusCode()).as(source).isEqualTo(400);
      assertThat(response.body()).doesNotContain("secret");
    }
  }

  @Test
  void rejectsMalformedBodiesAndUnknownFields() throws Exception {
    start(null, WRITES_STUBS);
    String dir = sourceDir.toString();
    List<String> bad =
        List.of(
            "",
            "[]",
            "{\"source\":5}",
            "{\"source\":null}",
            "{\"source\":\"" + dir + "\",\"extra\":1}",
            "{\"source\":\"" + dir + "\"} x");
    for (String body : bad) {
      assertThat(postJob(body, "application/json").statusCode()).as(body).isEqualTo(400);
    }
  }

  @Test
  void bodyOverTheLimitIs413() throws Exception {
    start(null, WRITES_STUBS);
    String body = "{\"source\":\"" + "a".repeat(64 * 1024) + "\"}";
    assertThat(postJob(body, "application/json").statusCode()).isEqualTo(413);
  }

  @Test
  void refusesNewJobsWhenTwentyAreActive() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    start(
        null,
        (source, out) -> {
          release.await();
          return WRITES_STUBS.run(source, out);
        });
    try {
      for (int i = 0; i < 20; i++) {
        submit(sourceDir.toString());
      }
      HttpResponse<String> full = postJob(JSON.writeValueAsString(Map.of("source", sourceDir.toString())), "application/json");
      assertThat(full.statusCode()).isEqualTo(429);
      assertThat(JSON.readTree(full.body()).get("error").asText()).isEqualTo("too many queued jobs");
    } finally {
      release.countDown();
    }
  }

  @Test
  void timedOutAnalysisFailsAndNextJobWaitsForTheOrphanedRun() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger runs = new AtomicInteger();
    startWith(
        (source, out) -> {
          if (runs.incrementAndGet() == 1) {
            awaitIgnoringInterrupts(release);
            return 0;
          }
          return WRITES_STUBS.run(source, out);
        },
        Duration.ofSeconds(2),
        100);
    String second = null;
    try {
      JsonNode first = awaitTerminal(submit(sourceDir.toString()));
      assertThat(first.get("status").asText()).isEqualTo("FAILED");
      assertThat(first.get("error").asText()).startsWith("analysis timed out");
      second = submit(sourceDir.toString());
      Thread.sleep(1_000);
      assertThat(statusOf(second)).isEqualTo("QUEUED");
      assertThat(runs.get()).isEqualTo(1);
    } finally {
      release.countDown();
    }
    assertThat(awaitTerminal(second).get("status").asText()).isEqualTo("DONE");
    assertThat(runs.get()).isEqualTo(2);
  }

  @Test
  void cancelWithoutJsonContentTypeIs415AndLeavesTheJobAlone() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    startWith(
        (source, out) -> {
          release.await();
          return WRITES_STUBS.run(source, out);
        },
        Duration.ofMinutes(30),
        100);
    String id = submit(sourceDir.toString());
    try {
      awaitStatus(id, "ANALYZING");
      HttpRequest bare =
          request(base + "/api/jobs/" + id + "/cancel")
              .POST(BodyPublishers.noBody())
              .build();
      assertThat(send(bare).statusCode()).isEqualTo(415);
      assertThat(statusOf(id)).isEqualTo("ANALYZING");
    } finally {
      release.countDown();
    }
    assertThat(awaitTerminal(id).get("status").asText()).isEqualTo("DONE");
  }

  @Test
  void cancelWhileQueuedNeverRunsTheJob() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger runs = new AtomicInteger();
    startWith(
        (source, out) -> {
          runs.incrementAndGet();
          release.await();
          return WRITES_STUBS.run(source, out);
        },
        Duration.ofMinutes(30),
        100);
    try {
      String first = submit(sourceDir.toString());
      awaitStatus(first, "ANALYZING");
      String queued = submit(sourceDir.toString());
      HttpResponse<String> cancel = postCancel(queued);
      assertThat(cancel.statusCode()).isEqualTo(200);
      assertThat(JSON.readTree(cancel.body()).get("status").asText()).isEqualTo("CANCELLED");
    } finally {
      release.countDown();
    }
    assertThat(awaitTerminal(submit(sourceDir.toString())).get("status").asText()).isEqualTo("DONE");
    assertThat(runs.get()).isEqualTo(2);
  }

  @Test
  void cancelWhileAnalyzingInterruptsAndFreesTheWorker() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    startWith(
        (source, out) -> {
          release.await();
          return WRITES_STUBS.run(source, out);
        },
        Duration.ofMinutes(30),
        100);
    try {
      String id = submit(sourceDir.toString());
      awaitStatus(id, "ANALYZING");
      HttpResponse<String> cancel = postCancel(id);
      assertThat(cancel.statusCode()).isEqualTo(200);
      assertThat(JSON.readTree(cancel.body()).get("status").asText()).isEqualTo("CANCELLED");
      JsonNode job = awaitTerminal(id);
      assertThat(job.get("status").asText()).isEqualTo("CANCELLED");
      assertThat(job.get("error").asText()).isEqualTo("cancelled");
      assertThat(get("/api/jobs/" + id + "/audit").statusCode()).isEqualTo(409);
    } finally {
      release.countDown();
    }
  }

  @Test
  void cancelRejectsFinishedJobsUnknownIdsAndWrongMethods() throws Exception {
    start(null, WRITES_STUBS);
    String id = submit(sourceDir.toString());
    awaitTerminal(id);
    HttpResponse<String> conflict = postCancel(id);
    assertThat(conflict.statusCode()).isEqualTo(409);
    assertThat(JSON.readTree(conflict.body()).get("error").asText())
        .isEqualTo("job is DONE, not cancellable");
    assertThat(postCancel("no-such-job").statusCode()).isEqualTo(404);
    assertThat(get("/api/jobs/" + id + "/cancel").statusCode()).isEqualTo(405);
    assertThat(get("/api/jobs/" + id).statusCode()).isEqualTo(200);
  }

  @Test
  void finishedJobsBeyondTheLimitArePrunedWithTheirOutput() throws Exception {
    startWith(WRITES_STUBS, Duration.ofMinutes(30), 2);
    List<String> ids = new java.util.ArrayList<>();
    for (int i = 0; i < 4; i++) {
      String id = submit(sourceDir.toString());
      awaitTerminal(id);
      ids.add(id);
    }
    // Pruning runs on the worker right after a job finishes, so poll for the oldest ones to go.
    for (String old : List.of(ids.get(0), ids.get(1))) {
      awaitStatusCode("/api/jobs/" + old, 404);
      assertThat(Files.exists(tmp.resolve("data/jobs").resolve(old))).isFalse();
    }
    assertThat(get("/api/jobs/" + ids.get(2)).statusCode()).isEqualTo(200);
    assertThat(get("/api/jobs/" + ids.get(3)).statusCode()).isEqualTo(200);
  }

  @Test
  void artifactOfACancelledJobIsConflict() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    startWith(
        (source, out) -> {
          release.await();
          return WRITES_STUBS.run(source, out);
        },
        Duration.ofMinutes(30),
        100);
    try {
      String id = submit(sourceDir.toString());
      awaitStatus(id, "ANALYZING");
      assertThat(postCancel(id).statusCode()).isEqualTo(200);
      assertThat(get("/api/jobs/" + id + "/graph").statusCode()).isEqualTo(409);
    } finally {
      release.countDown();
    }
  }

  @Test
  void runnerExceptionFailsTheJobAndServerKeepsAnswering() throws Exception {
    start(null, (source, out) -> {
      throw new IllegalStateException("boom " + source);
    });
    String id = submit(sourceDir.toString());
    JsonNode job = awaitTerminal(id);
    assertThat(job.get("status").asText()).isEqualTo("FAILED");
    assertThat(job.get("error").asText()).startsWith("analysis failed: IllegalStateException: boom ");
    assertThat(get("/api/jobs").statusCode()).isEqualTo(200);
  }

  @Test
  void headAndOptionsWithoutCorsAre405() throws Exception {
    start(null, WRITES_STUBS);
    HttpRequest head =
        request(base + "/api/jobs").method("HEAD", BodyPublishers.noBody()).build();
    assertThat(send(head).statusCode()).isEqualTo(405);
    HttpRequest options =
        request(base + "/api/jobs").method("OPTIONS", BodyPublishers.noBody()).build();
    assertThat(send(options).statusCode()).isEqualTo(405);
  }

  @Test
  void unknownJobsArtifactsAndRoutesAre404() throws Exception {
    start(null, WRITES_STUBS);
    String id = submit(sourceDir.toString());
    awaitTerminal(id);
    assertThat(get("/api/jobs/no-such-job").statusCode()).isEqualTo(404);
    assertThat(get("/api/jobs/no-such-job/audit").statusCode()).isEqualTo(404);
    assertThat(get("/api/jobs/" + id + "/secrets").statusCode()).isEqualTo(404);
    assertThat(get("/api/jobs/" + id + "/..%2Faudit").statusCode()).isEqualTo(404);
    assertThat(get("/api/jobs/%2e%2e%2f%2e%2e%2fetc").statusCode()).isEqualTo(404);
    assertThat(get("/api/nope").statusCode()).isEqualTo(404);
  }

  @Test
  void wrongMethodIs405() throws Exception {
    start(null, WRITES_STUBS);
    String id = submit(sourceDir.toString());
    awaitTerminal(id);
    HttpRequest delete =
        request(base + "/api/jobs")
            .method("DELETE", BodyPublishers.noBody())
            .build();
    assertThat(send(delete).statusCode()).isEqualTo(405);
    HttpRequest post =
        request(base + "/api/jobs/" + id)
            .POST(BodyPublishers.noBody())
            .build();
    assertThat(send(post).statusCode()).isEqualTo(405);
  }

  @Test
  void artifactIsConflictUntilTheJobIsDone() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    start(
        null,
        (source, out) -> {
          release.await();
          return WRITES_STUBS.run(source, out);
        });
    String id = submit(sourceDir.toString());
    try {
      assertThat(get("/api/jobs/" + id + "/audit").statusCode()).isEqualTo(409);
    } finally {
      release.countDown();
    }
    assertThat(awaitTerminal(id).get("status").asText()).isEqualTo("DONE");
    assertThat(get("/api/jobs/" + id + "/audit").statusCode()).isEqualTo(200);
  }

  @Test
  void failedAnalysisReportsItsExitCode() throws Exception {
    start(null, (source, out) -> 1);
    String id = submit(sourceDir.toString());
    JsonNode job = awaitTerminal(id);
    assertThat(job.get("status").asText()).isEqualTo("FAILED");
    assertThat(job.get("error").asText()).isEqualTo("analysis exited with code 1");
    assertThat(get("/api/jobs/" + id + "/audit").statusCode()).isEqualTo(409);
  }

  @Test
  void optionsWithoutCorsNeedsTheTokenToo() throws Exception {
    start(null, WRITES_STUBS);
    HttpRequest options =
        HttpRequest.newBuilder(URI.create(base + "/api/jobs")).method("OPTIONS", BodyPublishers.noBody()).build();
    assertThat(send(options).statusCode()).isEqualTo(401);
  }

  @Test
  void noCorsHeadersByDefault() throws Exception {
    start(null, WRITES_STUBS);
    assertThat(get("/api/jobs").headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
  }

  @Test
  void corsOriginIsAnsweredWhenConfigured() throws Exception {
    String origin = "http://localhost:5173";
    start(origin, WRITES_STUBS);
    HttpRequest preflight =
        request(base + "/api/jobs")
            .method("OPTIONS", BodyPublishers.noBody())
            .header("Origin", origin)
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "content-type")
            .build();
    HttpResponse<String> response = send(preflight);
    assertThat(response.statusCode()).isEqualTo(204);
    assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue(origin);
    assertThat(response.headers().firstValue("Access-Control-Allow-Methods").orElse(""))
        .contains("POST");
    assertThat(response.headers().firstValue("Access-Control-Allow-Headers").orElse(""))
        .containsIgnoringCase("Content-Type");
    assertThat(get("/api/jobs").headers().firstValue("Access-Control-Allow-Origin"))
        .hasValue(origin);
  }

  /** Sends a raw request (HttpClient will not set Host) and returns the full response text. */
  private String rawResponse(String request) throws IOException {
    try (Socket socket = new Socket("127.0.0.1", server.port())) {
      socket.setSoTimeout(5_000);
      socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
      socket.getOutputStream().flush();
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void rejectsForeignOrMissingHostBeforeRouting() throws Exception {
    start("http://localhost:5173", WRITES_STUBS);
    String evil = rawResponse("GET /api/jobs HTTP/1.1\r\nHost: evil.example\r\nConnection: close\r\n\r\n");
    assertThat(evil).startsWith("HTTP/1.1 403").contains("forbidden host");
    String evilPort = rawResponse("GET /api/jobs HTTP/1.1\r\nHost: evil.example:" + server.port() + "\r\nConnection: close\r\n\r\n");
    assertThat(evilPort).startsWith("HTTP/1.1 403");
    String preflight = rawResponse("OPTIONS /api/jobs HTTP/1.1\r\nHost: evil.example\r\nOrigin: http://localhost:5173\r\nConnection: close\r\n\r\n");
    assertThat(preflight).startsWith("HTTP/1.1 403");
    String missing = rawResponse("GET /api/jobs HTTP/1.0\r\n\r\n");
    assertThat(missing).startsWith("HTTP/1.1 403").contains("forbidden host");
  }

  @Test
  void acceptsLoopbackHostNamesWithAnyPort() throws Exception {
    start(null, WRITES_STUBS);
    for (String host : List.of("localhost:" + server.port(), "127.0.0.1:" + server.port(), "[::1]:" + server.port(), "localhost")) {
      String response = rawResponse("GET /api/jobs HTTP/1.1\r\nHost: " + host + "\r\n" + ChcServer.TOKEN_HEADER + ": " + server.token() + "\r\nConnection: close\r\n\r\n");
      assertThat(response).as(host).startsWith("HTTP/1.1 200");
    }
  }

  @Test
  void requestWithoutTokenIs401() throws Exception {
    start(null, WRITES_STUBS);
    HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(base + "/api/jobs")).GET().build());
    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.body()).contains("X-Chc-Token");
  }

  @Test
  void requestWithWrongTokenIs401() throws Exception {
    start(null, WRITES_STUBS);
    String wrong = server.token() + "x";
    HttpResponse<String> list =
        send(HttpRequest.newBuilder(URI.create(base + "/api/jobs")).header("X-Chc-Token", wrong).GET().build());
    assertThat(list.statusCode()).isEqualTo(401);
    HttpResponse<String> create =
        send(
            HttpRequest.newBuilder(URI.create(base + "/api/jobs"))
                .header("Content-Type", "application/json")
                .header("X-Chc-Token", "not-the-token")
                .POST(BodyPublishers.ofString("{\"source\":\"" + sourceDir + "\"}"))
                .build());
    assertThat(create.statusCode()).isEqualTo(401);
    assertThat(get("/api/jobs").statusCode()).isEqualTo(200);
  }

  @Test
  void requestWithRightTokenIs200() throws Exception {
    start(null, WRITES_STUBS);
    assertThat(get("/api/jobs").statusCode()).isEqualTo(200);
  }

  @Test
  void configuredTokenIsUsedAndGeneratedTokensAreRandomUrlSafeBase64() throws Exception {
    server = new ChcServer(0, tmp.resolve("data"), null, WRITES_STUBS, Duration.ofMinutes(1), 100, "a-configured-token-1234");
    server.start();
    base = "http://127.0.0.1:" + server.port();
    assertThat(server.token()).isEqualTo("a-configured-token-1234");
    assertThat(get("/api/jobs").statusCode()).isEqualTo(200);
    assertThat(ChcServer.newToken()).isNotEqualTo(ChcServer.newToken()).matches("[A-Za-z0-9_-]{43}");
  }

  @Test
  void blankConfiguredTokenIsRefused() {
    assertThatThrownBy(() -> new ChcServer(0, tmp.resolve("data"), null, WRITES_STUBS, Duration.ofMinutes(1), 100, "  "))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void existingDataDirKeepsItsPermissionsAndNewOneIsOwnerOnly() throws Exception {
    Path existing = Files.createDirectories(tmp.resolve("shared"));
    Files.setPosixFilePermissions(existing, PosixFilePermissions.fromString("rwxr-xr-x"));
    server = new ChcServer(0, existing, null, WRITES_STUBS);
    server.start();
    assertThat(Files.getPosixFilePermissions(existing)).contains(PosixFilePermission.GROUP_READ);
    server.stop();

    Path fresh = tmp.resolve("fresh-data");
    server = new ChcServer(0, fresh, null, WRITES_STUBS);
    server.start();
    assertThat(Files.getPosixFilePermissions(fresh))
        .containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE);
  }

  @Test
  void bindsToLoopbackOnly() throws Exception {
    start(null, WRITES_STUBS);
    assertThat(server.address().getAddress().getHostAddress()).isEqualTo("127.0.0.1");
    assertThat(server.port()).isGreaterThan(0);
  }

  @Test
  void runsTheRealAuditOnAFixtureRepo() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server;
                public void run() { server.process(); }
              }
              """)
          .commit("bootstrap", bootstrap);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void shutdown() {}
              }
              """)
          .commit("add shutdown()", bootstrap.plusSeconds(400L * 86_400L));

      start(null, AnalysisRunner.AUDIT);
      String id = submit(repo.workingDir().toString());

      assertThat(awaitTerminal(id).get("status").asText()).isEqualTo("DONE");
      HttpResponse<String> audit = get("/api/jobs/" + id + "/audit");
      assertThat(audit.statusCode()).isEqualTo(200);
      assertThat(JSON.readTree(audit.body()).has("scorecard")).isTrue();
    }
  }
}
