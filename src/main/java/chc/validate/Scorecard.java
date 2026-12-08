package chc.validate;

import java.util.List;

/** The full scorecard — every A/B predictor scored against the C-series ground truth. */
public record Scorecard(List<ScorecardEntry> entries) {

  public Scorecard {
    entries = List.copyOf(entries);
  }
}
