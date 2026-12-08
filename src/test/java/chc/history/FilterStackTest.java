package chc.history;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FilterStackTest {

  private static final Instant FIRST_COMMIT_TIME = Instant.parse("2020-01-01T00:00:00Z");

  private final FilterStack filterStack = new FilterStack();

  private static Transaction transaction(
      String sha, String message, Instant commitTime, int parentCount, int entityCount) {
    Set<String> entities = new LinkedHashSet<>();
    for (int i = 0; i < entityCount; i++) {
      entities.add("pkg.Type" + i);
    }
    return new Transaction(sha, message, commitTime, parentCount, List.of(), entities, 0);
  }

  private static Transaction normal(String sha) {
    return transaction(sha, "normal change", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 1, 3);
  }

  @Test
  void keepsAnOrdinaryTransactionUntouched() {
    Transaction t = normal("s1");
    FilterStackResult result = filterStack.apply(List.of(t), FIRST_COMMIT_TIME);

    assertThat(result.survivors()).containsExactly(t);
    assertThat(result.dropCounts().values()).allMatch(count -> count == 0);
    assertThat(result.inputCount()).isEqualTo(1);
  }

  @Test
  void dropsMergeCommits() {
    Transaction merge =
        transaction("m1", "merge", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 2, 0);
    Transaction ordinary = normal("s1");

    FilterStackResult result = filterStack.apply(List.of(merge, ordinary), FIRST_COMMIT_TIME);

    assertThat(result.survivors()).containsExactly(ordinary);
    assertThat(result.dropCounts().get("merge-commit")).isEqualTo(1);
  }

  @Test
  void dropsCommitsTouchingMoreThanThirtyEntitiesButKeepsExactlyThirty() {
    Transaction atThreshold =
        transaction("s1", "big", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 1, 30);
    Transaction overThreshold =
        transaction("s2", "bigger", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 1, 31);

    FilterStackResult result =
        filterStack.apply(List.of(atThreshold, overThreshold), FIRST_COMMIT_TIME);

    assertThat(result.survivors()).containsExactly(atThreshold);
    assertThat(result.dropCounts().get("large-entity-count-30-rose")).isEqualTo(1);
  }

  @Test
  void reportsTheHundredClassCutAsAnIndependentOverlappingCount() {
    Transaction over30Under100 =
        transaction("s1", "big", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 1, 50);
    Transaction over100 =
        transaction("s2", "huge", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 1, 101);

    FilterStackResult result =
        filterStack.apply(List.of(over30Under100, over100), FIRST_COMMIT_TIME);

    // Both dropped by the 30-threshold filter already (it's the operative one), so nothing
    // survives.
    assertThat(result.survivors()).isEmpty();
    assertThat(result.dropCounts().get("large-entity-count-30-rose")).isEqualTo(2);
    // The 100-class filter is informational only: it's evaluated against the same
    // post-merge-filter population as the 30-filter, independently, purely for the report —
    // it never removes anything the 30-filter didn't already remove.
    assertThat(result.dropCounts().get("large-class-count-100-dambros")).isEqualTo(1);
  }

  @Test
  void dropsCommitsWithinTheFirstYearButKeepsExactlyOneYearOut() {
    Transaction atThreshold =
        transaction("s1", "early", FIRST_COMMIT_TIME.plus(365, ChronoUnit.DAYS), 1, 3);
    Transaction beforeThreshold =
        transaction("s2", "earlier", FIRST_COMMIT_TIME.plus(364, ChronoUnit.DAYS), 1, 3);

    FilterStackResult result =
        filterStack.apply(List.of(atThreshold, beforeThreshold), FIRST_COMMIT_TIME);

    assertThat(result.survivors()).containsExactly(atThreshold);
    assertThat(result.dropCounts().get("first-year-hassan")).isEqualTo(1);
  }

  @Test
  void dropsGeneratedOrMassMigrationCommitMessages() {
    Transaction generated =
        transaction(
            "s1", "Auto-generated update", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 1, 3);
    Transaction human = normal("s2");

    FilterStackResult result = filterStack.apply(List.of(generated, human), FIRST_COMMIT_TIME);

    assertThat(result.survivors()).containsExactly(human);
    assertThat(result.dropCounts().get("generated-or-mass-migration-message")).isEqualTo(1);
  }

  @Test
  void aTransactionDroppedByAnEarlierFilterIsNotAlsoCountedByALaterOne() {
    // A merge commit that would also fail the first-year filter is dropped once, by
    // merge-commit — first-year's count should not double-count it.
    Transaction earlyMerge = transaction("m1", "merge", FIRST_COMMIT_TIME, 2, 0);

    FilterStackResult result = filterStack.apply(List.of(earlyMerge), FIRST_COMMIT_TIME);

    assertThat(result.dropCounts().get("merge-commit")).isEqualTo(1);
    assertThat(result.dropCounts().get("first-year-hassan")).isEqualTo(0);
  }

  @Test
  void aggregatesNestedTypeCountAcrossAllInputTransactionsRegardlessOfFiltering() {
    Transaction t1 =
        new Transaction(
            "s1", "m", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 1, List.of(), Set.of("pkg.A"), 2);
    Transaction t2 =
        new Transaction(
            "s2", "m", FIRST_COMMIT_TIME.plus(400, ChronoUnit.DAYS), 2, List.of(), Set.of(), 5);

    FilterStackResult result = filterStack.apply(List.of(t1, t2), FIRST_COMMIT_TIME);

    assertThat(result.innerClassEntitiesExcluded()).isEqualTo(7);
  }
}
