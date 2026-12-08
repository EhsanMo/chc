package chc.cli;

import chc.replay.HistoricalReplay;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command(
    name = "replay",
    mixinStandardHelpOptions = true,
    description = "Replay historical Java API edits against their parent snapshots.")
public final class ReplayCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to the Java Git repository.")
  private Path root;

  @Option(names = {"-o", "--out"}, required = true, description = "Output directory.")
  private Path out;

  @Option(names = "--max-seeds", defaultValue = "200", description = "Maximum seeds to replay.")
  private int maxSeeds;

  @Option(names = "--k", defaultValue = "3", description = "Review slots per seed and ranker.")
  private int k;

  @Option(names = "--cut", defaultValue = "0.7", description = "Training fraction in (0, 1).")
  private double cut;

  @Override
  public Integer call() {
    try {
      if (!Files.isDirectory(root)) {
        throw new IllegalArgumentException("Not a directory: " + root);
      }
      if (maxSeeds < 1 || k < 1) {
        throw new IllegalArgumentException("--max-seeds and --k must be positive");
      }
      HistoricalReplay.run(root, out, maxSeeds, k, cut);
      for (String name : HistoricalReplay.OUTPUT_FILES) {
        System.out.println(out.resolve(name));
      }
      return 0;
    } catch (Exception e) {
      System.err.println("Failed to replay " + root + ": " + e.getMessage());
      return 1;
    }
  }
}
