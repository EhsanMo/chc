package chc.validate;

import chc.score.AnalysisReport;
import chc.score.PairScore;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reports Δ-window stability: for each pair of the {@code CoChangeJoiner} sweep windows already
 * present in the data, how well pairs' {@code AbsorptionRate} rankings at one window correlate
 * with the other. A new report over existing sweep data, not a new sweep.
 */
public final class ThresholdSensitivityAnalyzer {

  public ThresholdSensitivityReport analyze(AnalysisReport report) {
    List<Duration> windows = windowsIn(report);
    Map<WindowPair, Double> correlations = new LinkedHashMap<>();
    for (int i = 0; i < windows.size(); i++) {
      for (int j = i + 1; j < windows.size(); j++) {
        Duration a = windows.get(i);
        Duration b = windows.get(j);
        correlations.put(new WindowPair(a, b), correlate(report.pairScores(), a, b));
      }
    }
    return new ThresholdSensitivityReport(correlations);
  }

  private double correlate(List<PairScore> pairs, Duration a, Duration b) {
    double[] xs = new double[pairs.size()];
    double[] ys = new double[pairs.size()];
    for (int i = 0; i < pairs.size(); i++) {
      PairScore pair = pairs.get(i);
      Double aRate = pair.matrices().get(a).absorptionRate();
      Double bRate = pair.matrices().get(b).absorptionRate();
      xs[i] = aRate != null ? aRate : 0.0;
      ys[i] = bRate != null ? bRate : 0.0;
    }
    return Statistics.spearman(xs, ys);
  }

  private List<Duration> windowsIn(AnalysisReport report) {
    return report.pairScores().stream()
        .flatMap(p -> p.matrices().keySet().stream())
        .distinct()
        .sorted()
        .toList();
  }
}
