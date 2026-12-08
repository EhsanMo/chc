package chc.validate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import chc.history.FilterStackResult;
import chc.propagation.PropagationMatrix;
import chc.score.AnalysisReport;
import chc.score.PairScore;
import chc.structure.PairKey;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ThresholdSensitivityAnalyzerTest {

  private static final Duration ZERO = Duration.ZERO;
  private static final Duration D14 = Duration.ofDays(14);
  private static final Duration D30 = Duration.ofDays(30);

  private static PairScore pair(String server, int fpZero, int tnZero, int fp14, int tn14, int fp30, int tn30) {
    return new PairScore(
        new PairKey("pkg.Client", server),
        Map.of(
            ZERO, new PropagationMatrix(0, fpZero, tnZero, 0, fpZero),
            D14, new PropagationMatrix(0, fp14, tn14, 0, fp14),
            D30, new PropagationMatrix(0, fp30, tn30, 0, fp30)),
        D14,
        1,
        0,
        0,
        1,
        0.0,
        null,
        0,
        0,
        0,
        0.0,
        0.0,
        null,
        0.0,
        0.0,
        Double.NaN,
        Double.NaN,
        null,
        null,
        null,
        null);
  }

  @Test
  void correlatesAbsorptionRateRankingsAcrossEveryPairOfWindows() {
    // AbsorptionRate = tn / (tn + fp); the rank order (A < B < C) is preserved at every window.
    List<PairScore> pairs =
        List.of(
            pair("pkg.A", 4, 1, 7, 3, 6, 4), // 0.2, 0.3, 0.4
            pair("pkg.B", 1, 1, 2, 3, 3, 7), // 0.5, 0.6, 0.7
            pair("pkg.C", 1, 4, 1, 9, 1, 19)); // 0.8, 0.9, 0.95
    AnalysisReport report =
        new AnalysisReport(Path.of("."), new FilterStackResult(List.of(), Map.of(), 0, 0), pairs);

    ThresholdSensitivityReport result = new ThresholdSensitivityAnalyzer().analyze(report);

    assertThat(result.correlations()).hasSize(3);
    assertThat(result.correlations().get(new WindowPair(ZERO, D14))).isCloseTo(1.0, offset(1e-9));
    assertThat(result.correlations().get(new WindowPair(ZERO, D30))).isCloseTo(1.0, offset(1e-9));
    assertThat(result.correlations().get(new WindowPair(D14, D30))).isCloseTo(1.0, offset(1e-9));
  }
}
