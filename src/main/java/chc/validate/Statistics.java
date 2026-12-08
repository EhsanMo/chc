package chc.validate;

import java.util.Arrays;

public final class Statistics {

  private Statistics() {}

  public static double spearman(double[] x, double[] y) {
    if (x.length != y.length) {
      throw new IllegalArgumentException("x and y must be the same length");
    }
    if (x.length < 2) {
      return Double.NaN;
    }
    double[] rx = rank(x);
    double[] ry = rank(y);
    return pearson(rx, ry);
  }

  public static double auc(double[] scores, boolean[] labels) {
    if (scores.length != labels.length) {
      throw new IllegalArgumentException("scores and labels must be the same length");
    }
    int n = scores.length;
    double[] ranks = rank(scores);
    double positiveRankSum = 0;
    int positives = 0;
    for (int i = 0; i < n; i++) {
      if (labels[i]) {
        positiveRankSum += ranks[i];
        positives++;
      }
    }
    int negatives = n - positives;
    if (positives == 0 || negatives == 0) {
      return Double.NaN;
    }
    double u = positiveRankSum - positives * (positives + 1) / 2.0;
    return u / ((double) positives * negatives);
  }

  /**
   * OLS residuals of {@code x} after regressing on {@code z} (simple linear regression, not
   * rank-based) — used for "AUC | SLOC" residualization. Returns {@code x}
   * unchanged if {@code z} has zero variance (nothing to regress out).
   */
  public static double[] residualize(double[] x, double[] z) {
    if (x.length != z.length) {
      throw new IllegalArgumentException("x and z must be the same length");
    }
    int n = x.length;
    double meanX = Arrays.stream(x).average().orElse(0);
    double meanZ = Arrays.stream(z).average().orElse(0);
    double cov = 0;
    double varZ = 0;
    for (int i = 0; i < n; i++) {
      cov += (x[i] - meanX) * (z[i] - meanZ);
      varZ += (z[i] - meanZ) * (z[i] - meanZ);
    }
    if (varZ == 0) {
      return x.clone();
    }
    double slope = cov / varZ;
    double intercept = meanX - slope * meanZ;
    double[] residuals = new double[n];
    for (int i = 0; i < n; i++) {
      residuals[i] = x[i] - (intercept + slope * z[i]);
    }
    return residuals;
  }

  public static double[] rank(double[] values) {
    int n = values.length;
    Integer[] order = new Integer[n];
    for (int i = 0; i < n; i++) {
      order[i] = i;
    }
    Arrays.sort(order, (a, b) -> Double.compare(values[a], values[b]));
    double[] ranks = new double[n];
    int i = 0;
    while (i < n) {
      int j = i;
      while (j + 1 < n && values[order[j + 1]] == values[order[i]]) {
        j++;
      }
      double averageRank = (i + j) / 2.0 + 1;
      for (int k = i; k <= j; k++) {
        ranks[order[k]] = averageRank;
      }
      i = j + 1;
    }
    return ranks;
  }

  /**
   * Mann-Whitney U test (two-sided) for independent samples. Returns the smaller of U1 and U2.
   * NaN when either sample has fewer than 1 element.
   */
  public static double mannWhitneyU(double[] x, double[] y) {
    int n1 = x.length;
    int n2 = y.length;
    if (n1 == 0 || n2 == 0) {
      return Double.NaN;
    }
    double[] combined = new double[n1 + n2];
    int[] group = new int[n1 + n2];
    System.arraycopy(x, 0, combined, 0, n1);
    System.arraycopy(y, 0, combined, n1, n2);
    for (int i = 0; i < n1; i++) {
      group[i] = 0;
    }
    for (int i = n1; i < n1 + n2; i++) {
      group[i] = 1;
    }
    Integer[] order = new Integer[n1 + n2];
    for (int i = 0; i < n1 + n2; i++) {
      order[i] = i;
    }
    Arrays.sort(order, (a, b) -> Double.compare(combined[a], combined[b]));
    double[] ranks = new double[n1 + n2];
    int i = 0;
    while (i < n1 + n2) {
      int j = i;
      while (j + 1 < n1 + n2 && combined[order[j + 1]] == combined[order[i]]) {
        j++;
      }
      double averageRank = (i + j) / 2.0 + 1;
      for (int k = i; k <= j; k++) {
        ranks[order[k]] = averageRank;
      }
      i = j + 1;
    }
    double rankSum1 = 0;
    for (int idx = 0; idx < n1; idx++) {
      rankSum1 += ranks[idx];
    }
    double u1 = rankSum1 - n1 * (n1 + 1) / 2.0;
    double u2 = (double) n1 * n2 - u1;
    return Math.min(u1, u2);
  }

  /**
   * Cliff's δ effect size: (number of x &gt; y − number of x &lt; y) / (n1 × n2).
   * Returns NaN when either sample is empty.
   */
  public static double cliffsDelta(double[] x, double[] y) {
    int n1 = x.length;
    int n2 = y.length;
    if (n1 == 0 || n2 == 0) {
      return Double.NaN;
    }
    int more = 0;
    int less = 0;
    for (double xi : x) {
      for (double yi : y) {
        if (xi > yi) {
          more++;
        } else if (xi < yi) {
          less++;
        }
      }
    }
    return (double) (more - less) / (n1 * n2);
  }

  /** Median of a non-empty array. */
  public static double median(double[] values) {
    double[] sorted = values.clone();
    Arrays.sort(sorted);
    int n = sorted.length;
    if (n % 2 == 1) {
      return sorted[n / 2];
    }
    return (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0;
  }

  /** Interquartile range (Q3 − Q1) of a non-empty array. */
  public static double iqr(double[] values) {
    double[] sorted = values.clone();
    Arrays.sort(sorted);
    int n = sorted.length;
    double q1 = percentile(sorted, 0.25);
    double q3 = percentile(sorted, 0.75);
    return q3 - q1;
  }

  private static double percentile(double[] sorted, double p) {
    int n = sorted.length;
    double index = p * (n - 1);
    int lower = (int) Math.floor(index);
    int upper = (int) Math.ceil(index);
    if (lower == upper) {
      return sorted[lower];
    }
    double fraction = index - lower;
    return sorted[lower] * (1 - fraction) + sorted[upper] * fraction;
  }

  private static double pearson(double[] x, double[] y) {
    int n = x.length;
    double meanX = Arrays.stream(x).average().orElse(0);
    double meanY = Arrays.stream(y).average().orElse(0);
    double cov = 0;
    double varX = 0;
    double varY = 0;
    for (int i = 0; i < n; i++) {
      double dx = x[i] - meanX;
      double dy = y[i] - meanY;
      cov += dx * dy;
      varX += dx * dx;
      varY += dy * dy;
    }
    if (varX == 0 || varY == 0) {
      return Double.NaN;
    }
    return cov / Math.sqrt(varX * varY);
  }
}
