package chc.propagation;

import chc.history.Transaction;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * For each gated server commit (post edge-birth, same list {@code RepoScorer} already builds for
 * edge-gated), finds the client's earliest co-change within {@code maxWindow} and records the actual lag
 * — the Robbes et al. reaction-lag value itself, not just a boolean co-change-or-not, which
 * {@link CoChangeJoiner} already provides per swept Δ.
 */
public final class ReactionLagCalculator {

  public Optional<ReactionLagStats> reactionLag(
      List<CommitClassification> gatedServerCommits,
      List<Transaction> survivors,
      String clientFqn,
      Duration maxWindow) {
    List<Duration> lags = new ArrayList<>();
    for (CommitClassification commit : gatedServerCommits) {
      Instant start = commit.commitTime();
      Instant end = start.plus(maxWindow);
      survivors.stream()
          .filter(t -> !t.commitTime().isBefore(start) && !t.commitTime().isAfter(end))
          .filter(t -> t.entities().contains(clientFqn))
          .min(Comparator.comparing(Transaction::commitTime))
          .ifPresent(reaction -> lags.add(Duration.between(start, reaction.commitTime())));
    }
    if (lags.isEmpty()) {
      return Optional.empty();
    }
    lags.sort(Comparator.naturalOrder());
    return Optional.of(ReactionLagStats.of(lags));
  }
}
