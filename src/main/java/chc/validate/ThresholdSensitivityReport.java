package chc.validate;

import java.util.Map;

public record ThresholdSensitivityReport(Map<WindowPair, Double> correlations) {

  public ThresholdSensitivityReport {
    correlations = Map.copyOf(correlations);
  }
}
