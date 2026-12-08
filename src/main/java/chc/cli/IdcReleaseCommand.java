package chc.cli;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Release-level impact coupling (IDC) of one Java project.
 *
 * <p>Runs {@code python/idc_release.py}, which reuses the bundled reference mining driver; on Netty
 * it reproduces the driver's numbers. This is not {@code chc audit}'s IDC: that one estimates
 * volatility per commit, not per release. The target repo is never checked out.
 */
@Command(
    name = "idc-release",
    description =
        "Release-level IDC and out-degree per client class from release tags. "
            + "Needs python3 with tree-sitter (python/requirements-mining.txt).")
public final class IdcReleaseCommand implements Callable<Integer> {

  @Option(names = "--repo", required = true, description = "Local clone (never checked out).")
  Path repo;

  @Option(
      names = "--tags",
      required = true,
      split = ",",
      description = "Chronological release tags, comma separated; the last one is scored.")
  List<String> tags;

  @Option(names = "--out", required = true, description = "Output CSV.")
  Path out;

  @Option(names = "--count-only", description = "Only out-degree of the last tag (one tag is enough).")
  boolean countOnly;

  @Option(names = "--main-only", description = "Only files under /src/main/java/.")
  boolean mainOnly;

  @Option(names = "--name", description = "Project name (default: basename of --repo).")
  String name;

  @Option(names = "--work-dir", description = "Keep the working clone and cache here.")
  Path workDir;

  @Option(
      names = "--study-config",
      paramLabel = "NAME",
      description =
          "Apply the bundled configuration of a study system (spark, kafka, cassandra, netty, hadoop). "
              + "Without it a generic configuration is used.")
  String studyConfig;

  @Option(
      names = "--python",
      defaultValue = "${env:CHC_PYTHON:-python3}",
      description = "Python with tree-sitter (default: $CHC_PYTHON or python3).")
  String python;

  @Option(
      names = "--script",
      description = "Path to idc_release.py (default: $CHC_IDC_SCRIPT or python/ next to the jar).")
  Path script;

  @Override
  public Integer call() throws Exception {
    Path resolved = PythonScript.resolve(script, "CHC_IDC_SCRIPT", "idc_release.py");
    if (resolved == null) {
      System.err.println("idc_release.py not found; pass --script or set CHC_IDC_SCRIPT.");
      return 1;
    }
    List<String> cmd = buildCommand(resolved);
    return new ProcessBuilder(cmd).inheritIO().start().waitFor();
  }

  List<String> buildCommand(Path resolved) {
    List<String> cmd = new ArrayList<>(List.of(python, resolved.toString()));
    cmd.addAll(List.of("--repo", repo.toString(), "--out", out.toString(), "--tags"));
    cmd.addAll(tags);
    if (countOnly) cmd.add("--count-only");
    if (mainOnly) cmd.add("--main-only");
    if (name != null) cmd.addAll(List.of("--name", name));
    if (studyConfig != null) cmd.addAll(List.of("--study-config", studyConfig));
    if (workDir != null) cmd.addAll(List.of("--work-dir", workDir.toString()));
    return cmd;
  }
}
