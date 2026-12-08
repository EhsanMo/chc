package chc.cli;

import chc.changes.AtomicChange;
import chc.changes.AtomicChangeDiffer;
import chc.changes.ChangesSummaryWriter;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/** Decomposes one commit's edit into its Chianti atomic-change set and emits it as JSON. */
@Command(
    name = "changes",
    description = "Decompose one commit into Chianti atomic changes (AC/DC/AM/DM/CM/LC/...).")
public final class ChangesCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a Git repository.")
  private Path root;

  @Parameters(index = "1", description = "Commit to decompose: a SHA (full or short), HEAD, a branch or a tag.")
  private String sha;

  @Override
  public Integer call() throws IOException {
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }

    try {
      Transaction transaction = new HistoryExtractor().extractCommit(root, sha);
      if (transaction == null) {
        System.err.println("No commit " + sha + " found in " + root);
        return 1;
      }
      List<AtomicChange> changes = new AtomicChangeDiffer().diff(root, transaction);
      new ChangesSummaryWriter().write(changes, System.out);
      return 0;
    } catch (Exception e) {
      System.err.println("Failed to decompose " + sha + " in " + root + ": " + e.getMessage());
      return 1;
    }
  }
}
