package chc.propagation;

import chc.history.Transaction;
import java.util.List;

/**
 * ROSE's (Zimmermann et al.) classic transaction-database co-occurrence: raw same-commit counts
 * over the pair's own filtered history, independent of any structural edge or hidden/exposing
 * distinction — deliberately so, since ROSE's whole point is to surface coupling candidates the
 * structural graph doesn't know about (see the ROSE support/confidence and the null-model note on {@code
 * freq} being the same kind of edge-agnostic null-model measure).
 *
 * <p>{@code support} is symmetric; {@code confidence} is not — {@code conf(c⇒s)} and {@code
 * conf(s⇒c)} divide the same {@code support} by different denominators and neither is derived
 * from the other. No lift, no conviction — ROSE doesn't use them.
 */
public final class CoOccurrenceCalculator {

  /** Count of survivor transactions where both {@code clientFqn} and {@code serverFqn} appear. */
  public int support(List<Transaction> survivors, String clientFqn, String serverFqn) {
    int count = 0;
    for (Transaction transaction : survivors) {
      if (transaction.entities().contains(clientFqn) && transaction.entities().contains(serverFqn)) {
        count++;
      }
    }
    return count;
  }

  /** {@code support / freq} — {@code null} when {@code freq} is 0 rather than dividing by zero. */
  public Double confidence(int support, int freq) {
    return freq == 0 ? null : (double) support / freq;
  }
}
