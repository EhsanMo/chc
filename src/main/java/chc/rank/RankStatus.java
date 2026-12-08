package chc.rank;

/**
 * Whether {@link CalibrationCard}/{@link Ranking} could rank pairs at all: {@code RANKED} when at
 * least one fixed candidate is {@code PREDICTIVE} on the holdout scorecard, {@code REFUSED} when
 * none is. In the refused case no pair scores are written.
 */
public enum RankStatus {
  RANKED,
  REFUSED
}
