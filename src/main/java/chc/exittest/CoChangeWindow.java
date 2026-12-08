package chc.exittest;

import chc.history.Transaction;
import chc.propagation.CoChangeJoiner;
import chc.propagation.CommitClassification;
import chc.propagation.PropagationMatrix;
import chc.score.AnalysisReport;
import chc.score.RepoScorer;
import chc.structure.PairKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-pair {@code coChangeTruth} counts within an arbitrary time window, for the exit test. Same
 * recipe {@code chc.validate.ScorecardBuilder#buildHoldout} uses for its holdout label &mdash;
 * edge-gated server commits in the window, joined against filtered survivors via {@link
 * CoChangeJoiner}, counted over the headline window &mdash; generalised to a bounded window so
 * it backs both the eval-window ground truth ({@code [t2, end)}) and the "past co-change
 * support" baseline ({@code [start, t2)}), which must not see past its own boundary either.
 *
 * <p>A pair absent from the result had no in-window gated commit at all (equivalent to a count
 * of 0); callers default missing entries themselves rather than this class inventing zero-rows
 * for every pair in the repo.
 */
final class CoChangeWindow {

  private CoChangeWindow() {}

  /**
   * The same headline-window count, keyed on the given pairs instead of on {@code HEAD}'s graph:
   * for each pair, the survivors in the window that touch the server and have a
   * client survivor in the window within {@code [t, t + 14 d]} (the server commit itself
   * included, as in {@link CoChangeJoiner}). No edge-birth gate: the exit test keys on pairs that
   * exist in the {@code t2} snapshot. Pairs with no in-window server commit are absent.
   */
  static Map<PairKey, Integer> coChangeCounts(
      Collection<PairKey> pairs,
      List<Transaction> survivors,
      Instant fromInclusive,
      Instant toExclusive) {
    Map<String, List<Instant>> timesByEntity = new HashMap<>();
    for (Transaction t : survivors) {
      if ((fromInclusive != null && t.commitTime().isBefore(fromInclusive))
          || (toExclusive != null && !t.commitTime().isBefore(toExclusive))) {
        continue;
      }
      for (String entity : t.entities()) {
        timesByEntity.computeIfAbsent(entity, k -> new ArrayList<>()).add(t.commitTime());
      }
    }
    timesByEntity.values().forEach(Collections::sort);
    Map<PairKey, Integer> counts = new LinkedHashMap<>();
    for (PairKey key : pairs) {
      List<Instant> serverTimes = timesByEntity.get(key.server());
      if (serverTimes == null) {
        continue;
      }
      List<Instant> clientTimes = timesByEntity.getOrDefault(key.client(), List.of());
      int count = 0;
      for (Instant t : serverTimes) {
        int i = Collections.binarySearch(clientTimes, t);
        int first = i >= 0 ? i : -i - 1;
        while (first > 0 && clientTimes.get(first - 1).equals(t)) {
          first--;
        }
        if (first < clientTimes.size()
            && !clientTimes.get(first).isAfter(t.plus(RepoScorer.HEADLINE_WINDOW))) {
          count++;
        }
      }
      counts.put(key, count);
    }
    return counts;
  }

  /**
   * {@code fromInclusive}/{@code toExclusive} may each be {@code null} for an unbounded side.
   */
  static Map<PairKey, Integer> coChangeCounts(
      AnalysisReport report, Instant fromInclusive, Instant toExclusive) {
    List<Transaction> windowSurvivors =
        report.historySummary().survivors().stream()
            .filter(t -> fromInclusive == null || !t.commitTime().isBefore(fromInclusive))
            .filter(t -> toExclusive == null || t.commitTime().isBefore(toExclusive))
            .toList();
    CoChangeJoiner joiner = new CoChangeJoiner();
    Map<PairKey, Integer> counts = new LinkedHashMap<>();
    for (Map.Entry<PairKey, List<CommitClassification>> entry :
        report.gatedCommitsByPair().entrySet()) {
      List<CommitClassification> windowGated =
          entry.getValue().stream()
              .filter(c -> fromInclusive == null || !c.commitTime().isBefore(fromInclusive))
              .filter(c -> toExclusive == null || c.commitTime().isBefore(toExclusive))
              .toList();
      if (windowGated.isEmpty()) {
        continue;
      }
      Map<Duration, PropagationMatrix> matrices =
          joiner.join(
              entry.getKey(), windowGated, windowSurvivors, CoChangeJoiner.DEFAULT_DELTA_WINDOWS);
      PropagationMatrix headline = matrices.get(RepoScorer.HEADLINE_WINDOW);
      if (headline != null) {
        counts.put(entry.getKey(), headline.coChangeTruth());
      }
    }
    return counts;
  }
}
