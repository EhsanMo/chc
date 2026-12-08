package chc.validate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chc.history.Transaction;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TemporalSplitTest {

  private static Transaction tx(String sha, String time) {
    return new Transaction(sha, sha, Instant.parse(time), 1, List.of(), Set.of(), 0);
  }

  @Test
  void splitsChronologicallyAtTheCutFractionRegardlessOfInputOrder() {
    List<Transaction> shuffled =
        List.of(
            tx("c", "2021-03-01T00:00:00Z"),
            tx("a", "2021-01-01T00:00:00Z"),
            tx("e", "2021-05-01T00:00:00Z"),
            tx("b", "2021-02-01T00:00:00Z"),
            tx("d", "2021-04-01T00:00:00Z"));

    TemporalSplit split = TemporalSplit.at(shuffled, 0.6);

    assertThat(split.train()).extracting(Transaction::sha).containsExactly("a", "b", "c");
    assertThat(split.test()).extracting(Transaction::sha).containsExactly("d", "e");
    assertThat(split.cutTime()).isEqualTo(Instant.parse("2021-04-01T00:00:00Z"));
    assertThat(split.cut()).isEqualTo(0.6);
  }

  @Test
  void commitsSharingTheBoundaryTimestampAllLandInTheTestWindow() {
    // floor(0.5 * 4) = 2 → the cut falls between "b" and "c", but "b" and "c" share a
    // timestamp — a temporal split must not place two same-instant commits on opposite sides.
    List<Transaction> txs =
        List.of(
            tx("a", "2021-01-01T00:00:00Z"),
            tx("b", "2021-02-01T00:00:00Z"),
            tx("c", "2021-02-01T00:00:00Z"),
            tx("d", "2021-03-01T00:00:00Z"));

    TemporalSplit split = TemporalSplit.at(txs, 0.5);

    assertThat(split.train()).extracting(Transaction::sha).containsExactly("a");
    assertThat(split.test()).extracting(Transaction::sha).containsExactly("b", "c", "d");
  }

  @Test
  void emptyHistoryYieldsEmptyWindowsAndNoCutTime() {
    TemporalSplit split = TemporalSplit.at(List.of(), 0.7);

    assertThat(split.train()).isEmpty();
    assertThat(split.test()).isEmpty();
    assertThat(split.cutTime()).isNull();
    assertThat(split.summary())
        .isEqualTo(new TemporalSplit.Summary(0.7, null, 0, 0));
  }

  @Test
  void summaryCarriesTheCutAndWindowSizes() {
    TemporalSplit split =
        TemporalSplit.at(
            List.of(
                tx("a", "2021-01-01T00:00:00Z"),
                tx("b", "2021-02-01T00:00:00Z"),
                tx("c", "2021-03-01T00:00:00Z")),
            0.7);

    // floor(0.7 * 3) = 2 → train a, b; test c.
    assertThat(split.summary())
        .isEqualTo(new TemporalSplit.Summary(0.7, Instant.parse("2021-03-01T00:00:00Z"), 2, 1));
  }

  @Test
  void rejectsACutOutsideTheOpenUnitInterval() {
    assertThatThrownBy(() -> TemporalSplit.at(List.of(), 0.0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TemporalSplit.at(List.of(), 1.0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TemporalSplit.at(List.of(), Double.NaN))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void threeWaySplitsIntoTrainCalibTestAndEvalAtTheirOwnAbsoluteFractions() {
    // 10 transactions, one per month. cut1=0.5 → t1 at index 5 ("f"); cut2=0.8 → t2 at index 8
    // ("i"). train = a..e (0..5), calibration-test = f..h (5..8), eval = i..j (8..10).
    List<Transaction> txs =
        List.of(
            tx("a", "2021-01-01T00:00:00Z"), tx("b", "2021-02-01T00:00:00Z"),
            tx("c", "2021-03-01T00:00:00Z"), tx("d", "2021-04-01T00:00:00Z"),
            tx("e", "2021-05-01T00:00:00Z"), tx("f", "2021-06-01T00:00:00Z"),
            tx("g", "2021-07-01T00:00:00Z"), tx("h", "2021-08-01T00:00:00Z"),
            tx("i", "2021-09-01T00:00:00Z"), tx("j", "2021-10-01T00:00:00Z"));

    TemporalSplit.ThreeWay split = TemporalSplit.threeWay(txs, 0.5, 0.8);

    assertThat(split.t1()).isEqualTo(Instant.parse("2021-06-01T00:00:00Z"));
    assertThat(split.t2()).isEqualTo(Instant.parse("2021-09-01T00:00:00Z"));
    assertThat(split.t2Sha()).isEqualTo("i");
    assertThat(split.calibrationSplit().train()).extracting(Transaction::sha)
        .containsExactly("a", "b", "c", "d", "e");
    assertThat(split.calibrationSplit().test()).extracting(Transaction::sha)
        .containsExactly("f", "g", "h");
    assertThat(split.eval()).extracting(Transaction::sha).containsExactly("i", "j");
  }

  @Test
  void threeWayRejectsCutsOutOfOrderOrOutsideTheOpenInterval() {
    List<Transaction> txs = List.of(tx("a", "2021-01-01T00:00:00Z"));
    assertThatThrownBy(() -> TemporalSplit.threeWay(txs, 0.8, 0.5))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TemporalSplit.threeWay(txs, 0.5, 0.5))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TemporalSplit.threeWay(txs, 0.0, 0.5))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TemporalSplit.threeWay(txs, 0.5, 1.0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void threeWayRejectsAHistoryTooShortToLeaveATrainWindowBeforeT2() {
    // A single-transaction history: t2 lands on that one transaction, leaving nothing before
    // it for train/calibration-test.
    assertThatThrownBy(
            () -> TemporalSplit.threeWay(List.of(tx("a", "2021-01-01T00:00:00Z")), 0.1, 0.99))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no train-window transactions");
  }

  @Test
  void threeWayRejectsAnEmptyHistory() {
    assertThatThrownBy(() -> TemporalSplit.threeWay(List.of(), 0.5, 0.75))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no eval-window transactions");
  }

  @Test
  void threeWayHandlesTiesAtTheT2BoundaryWithoutCrashing() {
    // Six commits sharing t2's instant. Re-expressing cut1 as a fraction of the before-t2 sub-list
    // would give a ratio above 1.0 here and throw a misleading error about an internal derived
    // value. The direct index/time-based computation has no such ratio.
    List<Transaction> txs =
        List.of(
            tx("a", "2021-01-01T00:00:00Z"),
            tx("b", "2021-01-02T00:00:00Z"),
            tx("c", "2021-06-01T00:00:00Z"),
            tx("d", "2021-06-01T00:00:00Z"),
            tx("e", "2021-06-01T00:00:00Z"),
            tx("f", "2021-06-01T00:00:00Z"),
            tx("g", "2021-06-01T00:00:00Z"),
            tx("h", "2021-06-01T00:00:00Z"));
    // n=8; cut2=0.8 -> floor(6.4)=6 -> t2 lands on "g" (2021-06-01), which five other commits
    // share the instant of; cut1=0.3 -> floor(2.4)=2 -> t1 lands on "c" (also 2021-06-01).

    TemporalSplit.ThreeWay split = TemporalSplit.threeWay(txs, 0.3, 0.8);

    assertThat(split.t1()).isEqualTo(Instant.parse("2021-06-01T00:00:00Z"));
    assertThat(split.t2()).isEqualTo(Instant.parse("2021-06-01T00:00:00Z"));
    // t1 == t2 here, so the calibration-test window is correctly empty rather than crashing —
    // every commit at or after that shared instant lands in eval, per t2's own boundary rule.
    assertThat(split.calibrationSplit().train()).extracting(Transaction::sha)
        .containsExactly("a", "b");
    assertThat(split.calibrationSplit().test()).isEmpty();
    assertThat(split.eval()).extracting(Transaction::sha)
        .containsExactly("c", "d", "e", "f", "g", "h");
  }

  @Test
  void threeWayReproducesTheExactFloorCutForCasesThatUsedToDriftByOneIndex() {
    // Round-tripping cut1 through "a fraction of the
    // before-t2 sub-list" could silently land t1 one commit early. These two cases (n=30 with
    // the CLI's own defaults, and n=65) were confirmed to drift under that approach; the direct
    // index-based implementation must reproduce floor(cut * n) exactly.
    assertThreeWayLandsOnExactFloorIndex(30, 0.5, 0.75);
    assertThreeWayLandsOnExactFloorIndex(65, 0.4, 0.7);
    // A denser sweep of the same property.
    for (int n = 2; n <= 60; n++) {
      for (double cut1 = 0.1; cut1 < 0.5; cut1 += 0.1) {
        double cut2 = cut1 + 0.35;
        if (cut2 >= 1.0) {
          continue;
        }
        int firstT2 = (int) Math.floor(cut2 * n);
        if (firstT2 >= n || firstT2 <= (int) Math.floor(cut1 * n)) {
          continue; // outside threeWay's own preconditions for this n
        }
        assertThreeWayLandsOnExactFloorIndex(n, cut1, cut2);
      }
    }
  }

  private static void assertThreeWayLandsOnExactFloorIndex(int n, double cut1, double cut2) {
    List<Transaction> txs = new java.util.ArrayList<>();
    Instant start = Instant.parse("2021-01-01T00:00:00Z");
    for (int i = 0; i < n; i++) {
      txs.add(tx("t" + i, start.plusSeconds(i * 60L).toString()));
    }
    int expectedT1Index = (int) Math.floor(cut1 * n);
    int expectedT2Index = (int) Math.floor(cut2 * n);
    if (expectedT1Index == 0 || expectedT1Index >= expectedT2Index || expectedT2Index >= n) {
      return; // not a valid case for this n/cut1/cut2 combination (e.g. empty train window)
    }

    TemporalSplit.ThreeWay split = TemporalSplit.threeWay(txs, cut1, cut2);

    assertThat(split.t1())
        .as("n=%d cut1=%s -> expected index %d", n, cut1, expectedT1Index)
        .isEqualTo(txs.get(expectedT1Index).commitTime());
    assertThat(split.t2())
        .as("n=%d cut2=%s -> expected index %d", n, cut2, expectedT2Index)
        .isEqualTo(txs.get(expectedT2Index).commitTime());
  }
}
