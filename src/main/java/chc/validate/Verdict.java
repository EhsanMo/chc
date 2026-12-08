package chc.validate;

/** The four scorecard verdicts — see {@link ScorecardBuilder} for the classification rule. */
public enum Verdict {
  PREDICTIVE,
  SIZE_CONFOUNDED,
  NO_SIGNAL,
  INSUFFICIENT_EVIDENCE
}
