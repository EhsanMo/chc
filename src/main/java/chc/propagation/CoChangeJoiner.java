package chc.propagation;

import chc.history.Transaction;
import chc.structure.PairKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Joins one server's {@link CommitClassification} history against project-wide {@link
 * Transaction}s to find, per swept Δ-window, whether the client co-changed within {@code
 * [serverCommitTime, serverCommitTime + Δ]} — producing the 2×2 {@link PropagationMatrix}.
 *
 * <p>Robbes et al.: median client reaction lag is two weeks, not same-commit — Δ is a swept
 * parameter, never hardcoded to same-commit (see the live invariants in the class's own tests).
 */
public final class CoChangeJoiner {

  /** Robbes et al.'s sweep set: same-commit, 1d, 3d, 1w, 2w, 30d, 84d (Q3 reaction lag). */
  public static final List<Duration> DEFAULT_DELTA_WINDOWS =
      List.of(
          Duration.ZERO,
          Duration.ofDays(1),
          Duration.ofDays(3),
          Duration.ofDays(7),
          Duration.ofDays(14),
          Duration.ofDays(30),
          Duration.ofDays(84));

  public Map<Duration, PropagationMatrix> join(
      PairKey pairKey,
      List<CommitClassification> serverCommits,
      List<Transaction> allTransactions,
      List<Duration> deltaWindows) {
    List<Transaction> sorted = new ArrayList<>(allTransactions);
    sorted.sort(Comparator.comparing(Transaction::commitTime));
    Map<Duration, PropagationMatrix> matrices = new LinkedHashMap<>();
    for (Duration delta : deltaWindows) {
      int tp = 0;
      int fp = 0;
      int tn = 0;
      int fn = 0;
      int coChangeTruth = 0;
      for (CommitClassification commit : serverCommits) {
        boolean coChanged = clientCoChanged(commit, sorted, pairKey.client(), delta);
        if (coChanged) {
          coChangeTruth++;
        }
        if (commit.visibility() == Visibility.EXPOSING) {
          if (coChanged) {
            tp++;
          } else {
            fn++;
          }
        } else {
          if (coChanged) {
            fp++;
          } else {
            tn++;
          }
        }
      }
      matrices.put(delta, new PropagationMatrix(tp, fp, tn, fn, coChangeTruth));
    }
    return matrices;
  }

  private boolean clientCoChanged(
      CommitClassification serverCommit,
      List<Transaction> sorted,
      String clientFqn,
      Duration delta) {
    Instant start = serverCommit.commitTime();
    Instant end = start.plus(delta);
    int lo = lowerBound(sorted, start);
    int hi = upperBound(sorted, end);
    for (int i = lo; i < hi; i++) {
      if (sorted.get(i).entities().contains(clientFqn)) {
        return true;
      }
    }
    return false;
  }

  private int lowerBound(List<Transaction> sorted, Instant time) {
    int lo = 0, hi = sorted.size();
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (sorted.get(mid).commitTime().isBefore(time)) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    return lo;
  }

  private int upperBound(List<Transaction> sorted, Instant time) {
    int lo = 0, hi = sorted.size();
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (!sorted.get(mid).commitTime().isAfter(time)) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    return lo;
  }
}
