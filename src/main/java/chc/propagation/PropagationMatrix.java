package chc.propagation;

/**
 * Per-Δ 2×2 counts for one (client, server) pair, crossing {@link Visibility} against whether
 * the client co-changed within the window (the scoring model):
 *
 * <pre>
 *                     client co-changed   client did not
 *  exposing change     TP                  FN
 *  hidden change        FP (leaked)        TN (absorbed)
 * </pre>
 *
 * <p>{@code coChangeTruth} is the visibility-independent co-change count: how many server
 * commits had a client co-change within Δ, regardless of whether the change was exposing or
 * hidden. This is the non-circular target for AUC scoring — it does not depend on
 * any structural classification (used-API surface, exposure rule, etc.).
 *
 * <p>Rate metrics are probabilities governed by their own denominators — never summed across
 * pairs.
 */
public record PropagationMatrix(int tp, int fp, int tn, int fn, int coChangeTruth) {

  public int total() {
    return tp + fp + tn + fn;
  }

  /** Headline: fraction of hidden changes the client actually absorbed. */
  public Double absorptionRate() {
    return (tn + fp) == 0 ? null : (double) tn / (tn + fp);
  }

  /** Design property: fraction of all changes that were hidden at all. */
  public Double hidingCapacity() {
    return total() == 0 ? null : (double) (tn + fp) / total();
  }

  public Double leakRate() {
    return total() == 0 ? null : (double) fp / total();
  }

  public Double exposureRate() {
    return total() == 0 ? null : (double) (tp + fn) / total();
  }

  /** Convenience scalar in [-1,+1] — secondary to the vector above. */
  public Double shield() {
    return total() == 0 ? null : (double) (tn - fp) / total();
  }
}
