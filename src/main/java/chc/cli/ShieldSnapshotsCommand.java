package chc.cli;

import chc.shield.ShieldSnapshots;
import chc.shield.SnapshotPlanner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** Per-snapshot chain table. Structure only, no outcomes. */
@Command(
    name = "shield-snapshots",
    description =
        "Pick the yearly snapshots of one repo, run the detector on each, and "
            + "write the snapshot, chain and rename tables. Reads no outcome.")
public final class ShieldSnapshotsCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a Git repository.")
  private Path root;

  @Option(names = "--name", required = true, description = "System name used in the TSV rows.")
  private String name;

  @Option(names = "--head-sha", required = true, description = "Pinned corpus head_sha.")
  private String headSha;

  @Option(names = "--out", required = true, description = "Output directory.")
  private Path out;

  @Option(names = "--work", description = "Scratch directory (default: system temp).")
  private Path work;

  @Option(
      names = "--min-files",
      defaultValue = "" + SnapshotPlanner.DEFAULT_MIN_FILES,
      description = "Production Java files for the first snapshot (default: 50).")
  private int minFiles;

  @Override
  public Integer call() throws Exception {
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }
    Path scratch = work != null ? work : Path.of(System.getProperty("java.io.tmpdir"));
    Files.createDirectories(scratch);
    new ShieldSnapshots(minFiles, scratch).run(name, root, headSha, out);
    return 0;
  }
}
