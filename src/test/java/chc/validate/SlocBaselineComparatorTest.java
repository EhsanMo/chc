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
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SlocBaselineComparatorTest {

  private static final Duration HEADLINE = Duration.ofDays(14);

  private static PairScore pair(
      String server,
      int usedApiSurfaceSize,
      double implAccessRatio,
      int clientMethodCount,
      double sumImplAlpha,
      double sumIfaceAlpha,
      int tp,
      int tn) {
    return new PairScore(
        new PairKey("pkg.Client", server),
        Map.of(HEADLINE, new PropagationMatrix(tp, 0, tn, 0, tp)),
        HEADLINE,
        clientMethodCount,
        sumImplAlpha,
        sumIfaceAlpha,
        usedApiSurfaceSize,
        implAccessRatio,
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
  void ranksPredictorsAndDetectsWhenTheBestOneBeatsTheSlocBaseline() {
    List<PairScore> pairs =
        List.of(
            pair("pkg.A", 1, 0.1, 1, 0.1, 0.9, 0, 5),
            pair("pkg.B", 3, 0.5, 2, 1.0, 1.0, 2, 3),
            pair("pkg.C", 5, 0.9, 3, 2.0, 1.0, 4, 1));
    AnalysisReport report =
        new AnalysisReport(Path.of("."), new FilterStackResult(List.of(), Map.of(), 0, 0), pairs);
    Map<String, Integer> sloc = Map.of("pkg.A", 100, "pkg.B", 50, "pkg.C", 10);

    SlocBaselineReport result = new SlocBaselineComparator().compare(report, sloc);

    PredictorScore usedApiSurface = findPredictor(result, "usedApiSurfaceSize");
    assertThat(usedApiSurface.rho()).isCloseTo(1.0, offset(1e-9));
    assertThat(usedApiSurface.auc()).isCloseTo(1.0, offset(1e-9));
    assertThat(usedApiSurface.n()).isEqualTo(3);

    PredictorScore slocScore = findPredictor(result, "sloc");
    assertThat(slocScore.rho()).isCloseTo(-1.0, offset(1e-9));
    assertThat(slocScore.auc()).isCloseTo(0.0, offset(1e-9));
    assertThat(slocScore.n()).isEqualTo(3);

    assertThat(result.beatsSloc()).isTrue();
  }

  @Test
  void excludesPairsWithNoEvidenceAndPairsMissingASlocEntry() {
    List<PairScore> pairs =
        List.of(
            pair("pkg.A", 1, 0.1, 1, 0.1, 0.9, 0, 5),
            pair("pkg.B", 3, 0.5, 2, 1.0, 1.0, 2, 3),
            pair("pkg.NoEvidence", 9, 0.9, 9, 9.0, 9.0, 0, 0),
            pair("pkg.NoSloc", 9, 0.9, 9, 9.0, 9.0, 1, 1));
    AnalysisReport report =
        new AnalysisReport(Path.of("."), new FilterStackResult(List.of(), Map.of(), 0, 0), pairs);
    Map<String, Integer> sloc = Map.of("pkg.A", 100, "pkg.B", 50);

    SlocBaselineReport result = new SlocBaselineComparator().compare(report, sloc);

    assertThat(findPredictor(result, "sloc").n()).isEqualTo(2);
  }

  private static PredictorScore findPredictor(SlocBaselineReport result, String name) {
    Optional<PredictorScore> found =
        result.predictors().stream().filter(p -> p.name().equals(name)).findFirst();
    assertThat(found).as("predictor " + name).isPresent();
    return found.get();
  }
}
