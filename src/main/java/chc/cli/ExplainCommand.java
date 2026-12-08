package chc.cli;

import chc.explain.ExplainBuilder;
import chc.explain.ExplainJsonWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/**
 * Dumps one (client, server) edge commit by commit, in the fixed column set: the changed names
 * with their visibility, reach at the <em>parent</em> commit, whether the client's follow-up diff
 * touches the name at 0 d and 14 d, planned/deferred/surprise, the client's local pre-window
 * activity, and the formation-period flag.
 *
 * <p>This is the input to the hand labelling, not a result. Co-change is not an output column.
 */
@Command(
    name = "explain",
    description =
        "Dump one (client, server) edge commit by commit: name changes, reach at the parent "
            + "commit, and whether the client's follow-up diff touches the name.")
public final class ExplainCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a Git repository.")
  private Path root;

  @Parameters(index = "1", description = "Client type, fully qualified.")
  private String client;

  @Parameters(index = "2", description = "Server type, fully qualified.")
  private String server;

  @Override
  public Integer call() throws IOException {
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }
    try {
      new ExplainJsonWriter().write(new ExplainBuilder().explain(root, client, server), System.out);
      return 0;
    } catch (IllegalArgumentException e) {
      System.err.println(e.getMessage());
      return 1;
    } catch (Exception e) {
      System.err.println(
          "Failed to explain " + client + " -> " + server + " in " + root + ": " + e.getMessage());
      return 1;
    }
  }
}
