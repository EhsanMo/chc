package chc.validate;

import java.util.List;

/** {@code beatsSloc} is true iff the best non-SLOC predictor's AUC exceeds the SLOC baseline's. */
public record SlocBaselineReport(List<PredictorScore> predictors, boolean beatsSloc) {

  public SlocBaselineReport {
    predictors = List.copyOf(predictors);
  }
}
