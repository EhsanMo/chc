package chc.propagation;

import chc.structure.PairKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Classifies a server commit as {@link Origin#PRIMARY} or {@link Origin#SECONDARY} for one
 * (client, server) pair, based on whether any upstream class {@code u} — where {@code s} is a
 * client of {@code u} — had an {@link Visibility#EXPOSING} commit within {@code [t − Δ, t]}.
 *
 * <p>PRIMARY: {@code s} changed on its own account (no upstream EXPOSING in the window).
 * SECONDARY: such a {@code u} exists; {@code s}'s change is plausibly a ripple arriving from
 * {@code u}, and the question is whether {@code s} stops it or forwards it to {@code c}.
 *
 * <p>Chains are computed at depth 2 only — no transitive closure.
 */
public final class ChangeOrigin {

  private final Map<String, List<PairKey>> upstreamPairsByClient;
  private final Map<PairKey, List<Instant>> exposingTimesByPair;

  /**
   * @param classificationsByPair each (client, server) pair's own server-commit classifications,
   *     keyed by the unmodified {@link PairKey} (client, server) — a change is EXPOSING or HIDDEN
   *     relative to what the specific client uses on the server (see {@link ChangeClassifier}),
   *     so this must stay keyed by the full pair, never re-keyed down to the server alone. In
   *     practice this is the same {@code classificationsByPair} map {@link chc.score.RepoScorer}
   *     builds for scoring.
   * @param allPairs the full set of (client, server) pairs in the graph, needed to enumerate
   *     upstream edges for a given server.
   */
  public ChangeOrigin(
      Map<PairKey, List<CommitClassification>> classificationsByPair, Set<PairKey> allPairs) {
    Map<String, List<PairKey>> byClient = new LinkedHashMap<>();
    for (PairKey pair : allPairs) {
      byClient.computeIfAbsent(pair.client(), k -> new ArrayList<>()).add(pair);
    }
    this.upstreamPairsByClient = byClient;

    Map<PairKey, List<Instant>> exposingTimes = new LinkedHashMap<>();
    for (Map.Entry<PairKey, List<CommitClassification>> entry : classificationsByPair.entrySet()) {
      List<Instant> times =
          entry.getValue().stream()
              .filter(cc -> cc.visibility() == Visibility.EXPOSING)
              .map(CommitClassification::commitTime)
              .sorted()
              .toList();
      if (!times.isEmpty()) {
        exposingTimes.put(entry.getKey(), times);
      }
    }
    this.exposingTimesByPair = exposingTimes;
  }

  /**
   * Classify one server commit for one (client, server) pair.
   *
   * @param serverFqn the server class that changed
   * @param commitTime the commit's timestamp
   * @param delta the look-back window
   * @return PRIMARY if no upstream EXPOSING in [t − Δ, t], SECONDARY otherwise
   */
  public Origin classify(String serverFqn, Instant commitTime, Duration delta) {
    Instant windowStart = commitTime.minus(delta);

    // Enumerate upstream edges where serverFqn is the client (s is client of u) — indexed by
    // client FQN instead of scanning every pair in the graph.
    for (PairKey pair : upstreamPairsByClient.getOrDefault(serverFqn, List.of())) {
      List<Instant> exposingTimes = exposingTimesByPair.getOrDefault(pair, List.of());
      if (hasExposingInWindow(exposingTimes, windowStart, commitTime)) {
        return Origin.SECONDARY;
      }
    }
    return Origin.PRIMARY;
  }

  /**
   * {@code sortedTimes} is ascending; the window {@code [windowStart, commitTime]} is inclusive
   * on both ends. Binary-searches for the first candidate instead of scanning every EXPOSING
   * commit u ever had.
   */
  private boolean hasExposingInWindow(
      List<Instant> sortedTimes, Instant windowStart, Instant commitTime) {
    int idx = Collections.binarySearch(sortedTimes, windowStart);
    if (idx < 0) {
      idx = -idx - 1;
    }
    return idx < sortedTimes.size() && !sortedTimes.get(idx).isAfter(commitTime);
  }
}
