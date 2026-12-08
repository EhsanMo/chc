package chc.cli;

import chc.history.FilterStack;
import chc.history.FilterStackResult;
import chc.history.HistoryExtractor;
import chc.history.HistorySummaryWriter;
import chc.history.Transaction;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/**
 * Extracts a target repo's commit history as {@link Transaction}s, runs the five-filter
 * noise-reduction stack over it, and emits a JSON summary to stdout.
 */
@Command(
    name = "history",
    description = "Extract commit history and report filter-stack drop counts as JSON.")
public final class HistoryCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a Git repository.")
  private Path root;

  @Override
  public Integer call() throws IOException {
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }

    try {
      List<Transaction> transactions = new HistoryExtractor().extract(root);
      Instant firstCommitTime =
          transactions.isEmpty() ? Instant.EPOCH : transactions.get(0).commitTime();
      FilterStackResult result = new FilterStack().apply(transactions, firstCommitTime);
      new HistorySummaryWriter().write(result, System.out);
      return 0;
    } catch (Exception e) {
      System.err.println("Failed to extract history from " + root + ": " + e.getMessage());
      return 1;
    }
  }
}
