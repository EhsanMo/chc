package chc.propagation;

import java.time.Duration;
import java.util.List;

/**
 * Robbes et al.: median/Q3/max lag between a gated server commit and the client's earliest
 * co-change within the swept max window. There is no "empty" instance — a pair with zero
 * qualifying reactions is represented as no {@link ReactionLagStats} at all (see {@link
 * ReactionLagCalculator#reactionLag}), matching the "most pairs will have zero co-change
 * evidence — that is the expected result".
 *
 * <p>Percentiles use the nearest-rank method (no interpolation) — a documented approximation,
 * not a claim of reproducing Robbes et al.'s exact statistical procedure.
 */
public record ReactionLagStats(int reactionCount, Duration median, Duration q3, Duration max) {

  static ReactionLagStats of(List<Duration> sortedAscendingLags) {
    int n = sortedAscendingLags.size();
    return new ReactionLagStats(
        n,
        percentile(sortedAscendingLags, 0.5),
        percentile(sortedAscendingLags, 0.75),
        sortedAscendingLags.get(n - 1));
  }

  private static Duration percentile(List<Duration> sortedAscending, double fraction) {
    int index = (int) Math.ceil(fraction * sortedAscending.size()) - 1;
    return sortedAscending.get(Math.max(0, Math.min(index, sortedAscending.size() - 1)));
  }
}
