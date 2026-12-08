package chc.validate;

import chc.score.AnalysisReport;
import chc.score.PairScore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * Scores each existing structural predictor (the used-API, implementation-access and structural-component measures on {@link PairScore}) against the
 * SLOC baseline, over pairs with headline evidence and a known server SLOC.
 * Non-negotiable: the composite score must beat a plain SLOC baseline.
 *
 * <p>Ground truth is {@code coChangeTruth() > 0} — visibility-independent, so no
 * predictor here gets a circular assist from the EXPOSING classification's own UAS input.
 */
public final class SlocBaselineComparator {

  public SlocBaselineReport compare(AnalysisReport report, Map<String, Integer> sloc) {
    List<PairScore> pairs =
        report.pairScores().stream()
            .filter(p -> p.headline() != null && p.headline().total() > 0)
            .filter(p -> sloc.containsKey(p.key().server()))
            .toList();

    double[] exposureRate =
        pairs.stream()
            .mapToDouble(p -> { Double v = p.headline().exposureRate(); return v != null ? v : 0.0; })
            .toArray();
    boolean[] label = new boolean[pairs.size()];
    for (int i = 0; i < pairs.size(); i++) {
      label[i] = pairs.get(i).headline().coChangeTruth() > 0;
    }

    List<PredictorScore> scores = new ArrayList<>();
    scores.add(score("usedApiSurfaceSize", pairs, exposureRate, label, p -> (double) p.usedApiSurfaceSize()));
    scores.add(score("implAccessRatio", pairs, exposureRate, label, PairScore::implAccessRatio));
    scores.add(score("clientMethodCount", pairs, exposureRate, label, p -> (double) p.clientMethodCount()));
    scores.add(score("sumImplAlpha", pairs, exposureRate, label, PairScore::sumImplAlpha));
    scores.add(score("sumIfaceAlpha", pairs, exposureRate, label, PairScore::sumIfaceAlpha));
    PredictorScore slocScore =
        score("sloc", pairs, exposureRate, label, p -> (double) sloc.get(p.key().server()));
    scores.add(slocScore);

    double bestNonSloc =
        scores.stream()
            .filter(s -> !s.name().equals("sloc"))
            .mapToDouble(PredictorScore::auc)
            .filter(v -> !Double.isNaN(v))
            .max()
            .orElse(Double.NaN);

    boolean beatsSloc =
        !Double.isNaN(bestNonSloc) && !Double.isNaN(slocScore.auc()) && bestNonSloc > slocScore.auc();

    return new SlocBaselineReport(scores, beatsSloc);
  }

  private PredictorScore score(
      String name,
      List<PairScore> pairs,
      double[] exposureRate,
      boolean[] label,
      ToDoubleFunction<PairScore> extractor) {
    double[] values = pairs.stream().mapToDouble(extractor).toArray();
    double rho = Statistics.spearman(values, exposureRate);
    double auc = Statistics.auc(values, label);
    return new PredictorScore(name, rho, auc, pairs.size());
  }
}
