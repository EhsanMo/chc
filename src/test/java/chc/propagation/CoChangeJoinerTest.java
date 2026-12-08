package chc.propagation;

import static org.assertj.core.api.Assertions.assertThat;

import chc.history.Transaction;
import chc.structure.PairKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CoChangeJoinerTest {

  private static final PairKey PAIR = new PairKey("pkg.Client", "pkg.Server");
  private final CoChangeJoiner joiner = new CoChangeJoiner();

  private static Transaction serverCommit(String sha, Instant time) {
    return new Transaction(sha, "msg", time, 1, List.of(), Set.of(), 0);
  }

  private static Transaction touching(String sha, Instant time, String... entities) {
    return new Transaction(sha, "msg", time, 1, List.of(), Set.of(entities), 0);
  }

  @Test
  void allFourCellsAreCorrectAtSameCommitDelta() {
    Instant t0 = Instant.parse("2024-01-01T00:00:00Z");
    Instant t1 = Instant.parse("2024-02-01T00:00:00Z");
    Instant t2 = Instant.parse("2024-03-01T00:00:00Z");
    Instant t3 = Instant.parse("2024-04-01T00:00:00Z");

    CommitClassification exposingWithCoChange =
        new CommitClassification("tp", t0, Visibility.EXPOSING, List.of());
    CommitClassification exposingNoCoChange =
        new CommitClassification("fn", t1, Visibility.EXPOSING, List.of());
    CommitClassification hiddenWithCoChange =
        new CommitClassification("fp", t2, Visibility.HIDDEN, List.of());
    CommitClassification hiddenNoCoChange =
        new CommitClassification("tn", t3, Visibility.HIDDEN, List.of());

    List<Transaction> allTransactions =
        List.of(
            touching("tp", t0, "pkg.Client", "pkg.Server"),
            serverCommit("fn", t1),
            touching("fp", t2, "pkg.Client", "pkg.Server"),
            serverCommit("tn", t3));

    Map<Duration, PropagationMatrix> result =
        joiner.join(
            PAIR,
            List.of(exposingWithCoChange, exposingNoCoChange, hiddenWithCoChange, hiddenNoCoChange),
            allTransactions,
            List.of(Duration.ZERO));

    PropagationMatrix matrix = result.get(Duration.ZERO);
    assertThat(matrix.tp()).isEqualTo(1);
    assertThat(matrix.fn()).isEqualTo(1);
    assertThat(matrix.fp()).isEqualTo(1);
    assertThat(matrix.tn()).isEqualTo(1);
  }

  @Test
  void deltaSweepRevealsALaggedClientReactionThatSameCommitMisses() {
    Instant serverTime = Instant.parse("2024-01-01T00:00:00Z");
    Instant clientReactionTime = serverTime.plus(Duration.ofDays(13));

    CommitClassification exposing =
        new CommitClassification("srv", serverTime, Visibility.EXPOSING, List.of());
    List<Transaction> allTransactions =
        List.of(touching("cli", clientReactionTime, "pkg.Client"));

    Map<Duration, PropagationMatrix> result =
        joiner.join(
            PAIR,
            List.of(exposing),
            allTransactions,
            List.of(Duration.ofDays(7), Duration.ofDays(14)));

    assertThat(result.get(Duration.ofDays(7)).fn()).isEqualTo(1);
    assertThat(result.get(Duration.ofDays(7)).tp()).isEqualTo(0);
    assertThat(result.get(Duration.ofDays(14)).tp()).isEqualTo(1);
    assertThat(result.get(Duration.ofDays(14)).fn()).isEqualTo(0);
  }

  @Test
  void defaultDeltaWindowsMatchTheRobbesSweepSet() {
    assertThat(CoChangeJoiner.DEFAULT_DELTA_WINDOWS)
        .containsExactly(
            Duration.ZERO,
            Duration.ofDays(1),
            Duration.ofDays(3),
            Duration.ofDays(7),
            Duration.ofDays(14),
            Duration.ofDays(30),
            Duration.ofDays(84));
  }
}
