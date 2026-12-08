package chc.propagation;

import static org.assertj.core.api.Assertions.assertThat;

import chc.history.Transaction;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReactionLagCalculatorTest {

  private final ReactionLagCalculator calculator = new ReactionLagCalculator();
  private static final String CLIENT = "pkg.Client";
  private static final Duration MAX_WINDOW = Duration.ofDays(84);

  private static CommitClassification serverCommit(String sha, Instant time) {
    return new CommitClassification(sha, time, Visibility.HIDDEN, List.of());
  }

  private static Transaction touching(String sha, Instant time, String... entities) {
    return new Transaction(sha, "msg", time, 1, List.of(), Set.of(entities), 0);
  }

  @Test
  void recordsTheLagToTheEarliestClientReactionWithinTheWindow() {
    Instant serverTime = Instant.parse("2024-01-01T00:00:00Z");
    Instant earlyReaction = serverTime.plus(Duration.ofDays(2));
    Instant laterReaction = serverTime.plus(Duration.ofDays(5));

    List<CommitClassification> gated = List.of(serverCommit("srv", serverTime));
    List<Transaction> survivors =
        List.of(
            touching("srv", serverTime),
            touching("late", laterReaction, CLIENT),
            touching("early", earlyReaction, CLIENT));

    Optional<ReactionLagStats> stats =
        calculator.reactionLag(gated, survivors, CLIENT, MAX_WINDOW);

    assertThat(stats).isPresent();
    assertThat(stats.get().reactionCount()).isEqualTo(1);
    assertThat(stats.get().median()).isEqualTo(Duration.ofDays(2));
    assertThat(stats.get().max()).isEqualTo(Duration.ofDays(2));
  }

  @Test
  void ignoresAReactionThatArrivesAfterTheMaxWindow() {
    Instant serverTime = Instant.parse("2024-01-01T00:00:00Z");
    Instant tooLate = serverTime.plus(MAX_WINDOW).plus(Duration.ofDays(1));

    List<CommitClassification> gated = List.of(serverCommit("srv", serverTime));
    List<Transaction> survivors = List.of(touching("late", tooLate, CLIENT));

    Optional<ReactionLagStats> stats =
        calculator.reactionLag(gated, survivors, CLIENT, MAX_WINDOW);

    assertThat(stats).isEmpty();
  }

  @Test
  void computesMedianQ3AndMaxAcrossMultipleReactions() {
    Instant t0 = Instant.parse("2024-01-01T00:00:00Z");
    List<CommitClassification> gated =
        List.of(
            serverCommit("s1", t0),
            serverCommit("s2", t0.plus(Duration.ofDays(10))),
            serverCommit("s3", t0.plus(Duration.ofDays(20))),
            serverCommit("s4", t0.plus(Duration.ofDays(30))));
    List<Transaction> survivors =
        List.of(
            touching("r1", t0.plus(Duration.ofDays(1)), CLIENT),
            touching("r2", t0.plus(Duration.ofDays(12)), CLIENT),
            touching("r3", t0.plus(Duration.ofDays(23)), CLIENT),
            touching("r4", t0.plus(Duration.ofDays(34)), CLIENT));

    Optional<ReactionLagStats> stats =
        calculator.reactionLag(gated, survivors, CLIENT, MAX_WINDOW);

    // Lags: 1, 2, 3, 4 days.
    assertThat(stats).isPresent();
    assertThat(stats.get().reactionCount()).isEqualTo(4);
    assertThat(stats.get().median()).isEqualTo(Duration.ofDays(2));
    assertThat(stats.get().q3()).isEqualTo(Duration.ofDays(3));
    assertThat(stats.get().max()).isEqualTo(Duration.ofDays(4));
  }

  @Test
  void returnsEmptyWhenNoGatedCommitEverHasAQualifyingReaction() {
    Instant serverTime = Instant.parse("2024-01-01T00:00:00Z");
    List<CommitClassification> gated = List.of(serverCommit("srv", serverTime));
    List<Transaction> survivors = List.of(touching("srv", serverTime));

    Optional<ReactionLagStats> stats =
        calculator.reactionLag(gated, survivors, CLIENT, MAX_WINDOW);

    assertThat(stats).isEmpty();
  }
}
