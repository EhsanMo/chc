package chc.validate;

/** One metric's score against the pair set: Spearman {@code rho} vs headline exposure rate,
 * {@code auc} classifying {@code headline().coChangeTruth() > 0}, and {@code n} pairs used. */
public record PredictorScore(String name, double rho, double auc, int n) {}
