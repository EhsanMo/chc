package chc.cli;

import chc.score.AnalysisReport;
import chc.score.RepoScorer;
import chc.validate.CalibrationCalculator;
import chc.validate.CalibrationReport;
import chc.validate.SlocBaselineComparator;
import chc.validate.SlocBaselineReport;
import chc.validate.SlocCounter;
import chc.validate.ThresholdSensitivityAnalyzer;
import chc.validate.ThresholdSensitivityReport;
import chc.validate.ValidationJsonWriter;
import chc.validate.ValidationReport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * Grades the existing propagation score: does it beat a plain SLOC baseline (the
 * non-negotiable), do the pipeline's rates fall within Zhong et al.'s calibration bands, and
 * how stable are pair rankings across the Δ-window sweep. A diagnostic, not the analyst-facing
 * report {@code chc analyze} already produces.
 */
@Command(
    name = "validate",
    description =
        "Check the propagation score against a SLOC baseline, literature calibration "
            + "constants, and Δ-window threshold sensitivity.")
public final class ValidateCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a directory containing Java source and a git repo.")
  private Path root;

  @Option(names = {"-o", "--out"}, description = "Output directory for validation.json.")
  private Path outDir = Path.of("chc-validate");

  @Override
  public Integer call() throws IOException {
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }

    try {
      AnalysisReport report = new RepoScorer().analyze(root);
      Map<String, Integer> sloc = new SlocCounter().count(root);

      SlocBaselineReport slocBaseline = new SlocBaselineComparator().compare(report, sloc);
      CalibrationReport calibration = new CalibrationCalculator().calculate(root, report);
      ThresholdSensitivityReport sensitivity = new ThresholdSensitivityAnalyzer().analyze(report);

      ValidationReport validation = new ValidationReport(slocBaseline, calibration, sensitivity);

      Files.createDirectories(outDir);
      Path jsonFile = outDir.resolve("validation.json");
      new ValidationJsonWriter().write(validation, jsonFile);

      System.out.println(jsonFile);
      System.out.println("beatsSloc: " + slocBaseline.beatsSloc());
      System.out.println("rho: " + calibration.rho() + " (" + calibration.rhoVerdict() + ")");
      System.out.println("sigma: " + calibration.sigma() + " (" + calibration.sigmaVerdict() + ")");
      System.out.println("gamma: " + calibration.gamma() + " (" + calibration.gammaVerdict() + ")");
      return 0;
    } catch (Exception e) {
      System.err.println("Failed to validate " + root + ": " + e.getMessage());
      return 1;
    }
  }
}
