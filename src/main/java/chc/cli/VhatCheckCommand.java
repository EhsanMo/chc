package chc.cli;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command(
    name = "vhat-check",
    description = "Check how well v-hat predicts interface changes in holdout transitions. Needs Python 3.10 or newer.")
public final class VhatCheckCommand implements Callable<Integer> {

  @Parameters(
      index = "0",
      arity = "1",
      paramLabel = "RESULTS_DIR",
      description = "Results directory with one folder per system containing interface_changes_<sys>.csv "
          + "and edges_<sys>_w*.csv, as written by the reference study driver.")
  Path results;

  @Option(
      names = "--python",
      defaultValue = "${env:CHC_PYTHON:-python3}",
      description = "Python executable (default: $CHC_PYTHON or python3).")
  String python;

  @Option(
      names = "--script",
      description = "Path to vhat_holdout_check.py (default: $CHC_VHAT_SCRIPT or python/ next to the jar).")
  Path script;

  @Override
  public Integer call() throws Exception {
    Path resolved = PythonScript.resolve(script, "CHC_VHAT_SCRIPT", "vhat_holdout_check.py");
    if (resolved == null) {
      System.err.println("vhat_holdout_check.py not found; pass --script or set CHC_VHAT_SCRIPT.");
      return 1;
    }
    return new ProcessBuilder(buildCommand(resolved)).inheritIO().start().waitFor();
  }

  List<String> buildCommand(Path resolved) {
    return new ArrayList<>(List.of(python, resolved.toString(), results.toString()));
  }
}
