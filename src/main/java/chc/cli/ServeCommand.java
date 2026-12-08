package chc.cli;

import chc.server.AnalysisRunner;
import chc.server.ChcServer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Runs the local HTTP intake API until killed. Binds 127.0.0.1 only. Every request must carry the
 * access token in the X-Chc-Token header: a random one is generated and printed to stderr unless
 * --token or CHC_SERVE_TOKEN is set. Intended for a single-user machine.
 */
@Command(
    name = "serve",
    description =
        "Run the local HTTP intake API (127.0.0.1 only): submit a source, run the audit, "
            + "fetch the results.")
public final class ServeCommand implements Callable<Integer> {

  @Option(names = "--port", defaultValue = "8787", description = "Port to listen on (127.0.0.1).")
  private int port;

  @Option(
      names = "--data-dir",
      defaultValue = "${sys:user.home}/.chc",
      description = "Directory for cloned sources and job outputs.")
  private Path dataDir;

  @Option(
      names = "--cors-origin",
      description = "Allow this one browser origin, e.g. http://localhost:5173. Off by default.")
  private String corsOrigin;

  @Option(
      names = "--token",
      description =
          "Access token for the X-Chc-Token header (at least 16 characters). Prefer CHC_SERVE_TOKEN: "
              + "a value given here is visible to other local users in the process list. Defaults to "
              + "CHC_SERVE_TOKEN, or a random token printed at startup.")
  private String token;

  @Option(
      names = "--analysis-timeout",
      defaultValue = "1800",
      description = "Abort an analysis after this many seconds.")
  private int analysisTimeout;

  @Override
  public Integer call() throws Exception {
    if (corsOrigin != null && !corsOrigin.matches("https?://[^\\s/]+")) {
      System.err.println("--cors-origin must be an origin such as http://localhost:5173");
      return 2;
    }
    if (analysisTimeout < 1) {
      System.err.println("--analysis-timeout must be at least 1 second");
      return 2;
    }
    String configured = token != null ? token : System.getenv("CHC_SERVE_TOKEN");
    if (configured != null && configured.isBlank()) {
      System.err.println("the access token must not be blank (--token or CHC_SERVE_TOKEN)");
      return 2;
    }
    if (configured != null && configured.length() < 16) {
      System.err.println("the access token must be at least 16 characters (--token or CHC_SERVE_TOKEN)");
      return 2;
    }
    ChcServer server =
        new ChcServer(
            port,
            dataDir,
            corsOrigin,
            AnalysisRunner.AUDIT,
            Duration.ofSeconds(analysisTimeout),
            100,
            configured);
    server.start();
    Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
    System.out.println(
        "chc serve listening on http://127.0.0.1:" + server.port() + " (data dir " + dataDir + ")");
    if (configured == null) {
      // Printed once, here only: the token is never written to a file or logged again.
      System.err.println(
          "chc serve access token (send as X-Chc-Token on every /api request): " + server.token());
    }
    new CountDownLatch(1).await();
    return 0;
  }
}
