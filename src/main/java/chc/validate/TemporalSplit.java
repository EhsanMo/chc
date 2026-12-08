package chc.validate;

import chc.history.Transaction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A chronological train/test split of commit history for the temporal-holdout scorecard. The first
 * {@code cut} fraction of transactions by commit time is the training window; everything at or
 * after {@link #cutTime} is the test window. The boundary is a point in time, not an index: commits
 * sharing the boundary instant all land on the test side, so no two same-instant commits are ever
 * split.
 *
 * <p>Deliberately chronological rather than random: a history-derived predictor scored on a random
 * split sees the future of every pair it predicts, which is exactly the leak the holdout exists to
 * rule out.
 *
 * @param cut the requested training fraction, in {@code (0, 1)}
 * @param cutTime the first test-window instant, or {@code null} when the history is empty
 */
public record TemporalSplit(
    double cut, Instant cutTime, List<Transaction> train, List<Transaction> test) {

  public TemporalSplit {
    train = List.copyOf(train);
    test = List.copyOf(test);
  }

  /** Splits {@code transactions} (any order) at the first {@code cut} fraction by commit time. */
  public static TemporalSplit at(List<Transaction> transactions, double cut) {
    if (!(cut > 0.0 && cut < 1.0)) {
      throw new IllegalArgumentException("holdout cut must be in (0, 1), got " + cut);
    }
    List<Transaction> sorted = new ArrayList<>(transactions);
    sorted.sort(Comparator.comparing(Transaction::commitTime));
    int firstTest = (int) Math.floor(cut * sorted.size());
    if (firstTest >= sorted.size()) {
      return new TemporalSplit(cut, null, sorted, List.of());
    }
    Instant cutTime = sorted.get(firstTest).commitTime();
    List<Transaction> train = sorted.stream().filter(t -> t.commitTime().isBefore(cutTime)).toList();
    List<Transaction> test = sorted.stream().filter(t -> !t.commitTime().isBefore(cutTime)).toList();
    return new TemporalSplit(cut, cutTime, train, test);
  }

  /** The report-facing description of this split &mdash; sizes and boundary, not the commits. */
  public Summary summary() {
    return new Summary(cut, cutTime, train.size(), test.size());
  }

  /** What {@code audit.json}'s {@code holdout} object carries. */
  public record Summary(double cut, Instant cutTime, int trainTransactions, int testTransactions) {}

  /**
   * Splits {@code transactions} chronologically into three windows &mdash; train ({@code t0..t1}),
   * calibration-test ({@code t1..t2}) and eval ({@code t2..end}) &mdash; for the exit test.
   * {@code cut1} and {@code cut2} are both fractions of the full history, {@code 0 < cut1 < cut2 < 1};
   * {@code t1}/{@code t2} are each the {@code floor(cut * n)}-th transaction's own instant, the same
   * convention {@link #at} uses for {@link #cutTime}. They are computed directly from indices into
   * the one sorted list, never by re-expressing {@code cut1} as a fraction of a smaller sub-list:
   * rounding twice through a ratio does not reliably reproduce {@code floor(cut1 * n)}, and the
   * ratio can exceed 1 when ties at {@code t2}'s instant make the before-{@code t2} sub-list shorter
   * than {@code floor(cut2 * n)}. The calibration split (train {@code t0..t1}, test {@code t1..t2})
   * is therefore built directly rather than through {@link #at}. Its label must additionally be
   * capped below {@code t2} (see {@code ScorecardBuilder#buildHoldout} with an explicit
   * {@code testEndExclusive}), since restricting the input list here does not bound
   * {@code AnalysisReport}-derived labels, which range over the whole repo history.
   */
  public static ThreeWay threeWay(List<Transaction> transactions, double cut1, double cut2) {
    if (!(cut1 > 0.0 && cut1 < cut2 && cut2 < 1.0)) {
      throw new IllegalArgumentException(
          "exit-test cuts must satisfy 0 < cut1 < cut2 < 1, got cut1=" + cut1 + " cut2=" + cut2);
    }
    List<Transaction> sorted = new ArrayList<>(transactions);
    sorted.sort(Comparator.comparing(Transaction::commitTime));
    int n = sorted.size();
    int firstT1 = (int) Math.floor(cut1 * n);
    int firstT2 = (int) Math.floor(cut2 * n);
    if (firstT2 >= n) {
      throw new IllegalArgumentException(
          "cut2=" + cut2 + " leaves no eval-window transactions in a history of " + n);
    }
    // firstT1 < n always holds because cut1 < cut2 bounds it, so this is always a valid index.
    Instant t1 = sorted.get(firstT1).commitTime();
    Transaction t2Boundary = sorted.get(firstT2);
    Instant t2 = t2Boundary.commitTime();

    List<Transaction> train = sorted.stream().filter(t -> t.commitTime().isBefore(t1)).toList();
    List<Transaction> calibTest =
        sorted.stream()
            .filter(t -> !t.commitTime().isBefore(t1) && t.commitTime().isBefore(t2))
            .toList();
    List<Transaction> eval = sorted.stream().filter(t -> !t.commitTime().isBefore(t2)).toList();
    if (train.isEmpty()) {
      throw new IllegalArgumentException(
          "cut1=" + cut1 + " leaves no train-window transactions before t1");
    }
    TemporalSplit calibrationSplit = new TemporalSplit(cut1, t1, train, calibTest);
    return new ThreeWay(cut1, cut2, t1, t2, t2Boundary.sha(), calibrationSplit, eval);
  }

  /**
   * The result of {@link #threeWay}. {@code calibrationSplit} is {@code t0..t1} vs {@code t1..t2}
   * (its own {@code test()} already excludes {@code t2..end}); {@code eval} is {@code t2..end}.
   * {@code t2Sha} is the first eval-window commit, the checkout used to measure structure at
   * {@code t2}.
   */
  public record ThreeWay(
      double cut1,
      double cut2,
      Instant t1,
      Instant t2,
      String t2Sha,
      TemporalSplit calibrationSplit,
      List<Transaction> eval) {}
}
