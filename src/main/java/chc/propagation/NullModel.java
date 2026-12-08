package chc.propagation;

/**
 * Estimates the baseline co-change rate for a (client, server) pair using independent
 * change frequencies — the null model against which observed co-change is judged coincidental
 * or not.
 *
 * <p>Under the null hypothesis of independence, the probability that a server commit also
 * touches the client is {@code p0 = freq(c) / totalCommits}. The expected number of co-changes
 * across {@code n} server commits is {@code n * p0}. The observed / expected ratio is
 * {@code lift}. A binomial tail test (not Fisher's exact) gives the
 * one-sided p-value: P(X ≥ observed) under Binomial(n, p0).
 *
 * <p>Why binomial tail, not Fisher's exact: Fisher's exact tests association in a 2×2
 * contingency table, but our data is not a fixed-margins table — the row margins (server
 * commits with/without co-change) are fixed by construction (every server commit is counted),
 * and the column margin (client commits) is a property of the whole history, not a
 * conditioning variable. The binomial model directly captures the generative process: each
 * server commit is an independent trial with success probability p0. Fisher's exact would
 * additionally condition on the observed number of client co-changes, which over-restricts
 * the null distribution and produces anticonservative p-values when marginals are not fixed
 * by the experimental design.
 */
public record NullModel(double p0, double expectedFp, double lift, double pValue) {

  /**
   * Computes the null model for a pair.
   *
   * @param n number of server commits (the denominator for the propagation matrix — total
   *     changes against which co-change is measured)
   * @param coChangeTruth visibility-independent co-change count (client actually changed within
   *     Δ)
   * @param freqClient total number of surviving commits touching the client class
   * @param freqServer total number of surviving commits touching the server class
   * @param totalCommits total number of surviving commits in the repository
   */
  public static NullModel compute(
      int n, int coChangeTruth, int freqClient, int freqServer, int totalCommits) {
    if (totalCommits == 0 || n == 0) {
      return new NullModel(0.0, 0.0, Double.NaN, Double.NaN);
    }
    double p0 = (double) freqClient / totalCommits;
    double expected = n * p0;
    double lift = expected == 0 ? (coChangeTruth == 0 ? 1.0 : Double.POSITIVE_INFINITY) : (double) coChangeTruth / expected;
    double pValue = binomialSurvival(n, p0, coChangeTruth);
    return new NullModel(p0, expected, lift, pValue);
  }

  /**
   * Survival function of the binomial distribution: P(X ≥ k) for X ~ Binomial(n, p). Computed
   * as 1 - CDF(k-1) = sum_{j=k}^{n} C(n,j) * p^j * (1-p)^(n-j).
   *
   * <p>For large n, uses the regularized incomplete beta function to avoid overflow from
   * computing binomial coefficients directly.
   */
  static double binomialSurvival(int n, double p, int k) {
    if (k <= 0) {
      return 1.0;
    }
    if (k > n) {
      return 0.0;
    }
    if (p == 0.0) {
      return k == 0 ? 1.0 : 0.0;
    }
    if (p == 1.0) {
      return k <= n ? 1.0 : 0.0;
    }
    // Survival function P(X >= k) = I_p(k, n-k+1) (regularized incomplete beta)
    return regularizedIncompleteBeta(p, k, n - k + 1);
  }

  /**
   * Regularized incomplete beta function I_x(a, b) via continued fraction (Lentz's method).
   * Converges quickly for the small integer arguments we encounter here.
   */
  static double regularizedIncompleteBeta(double x, int a, int b) {
    if (x <= 0.0) {
      return 0.0;
    }
    if (x >= 1.0) {
      return 1.0;
    }
    // Use the continued fraction representation
    double lnBeta = lnGamma(a) + lnGamma(b) - lnGamma(a + b);
    double front =
        Math.exp(Math.log(x) * a + Math.log(1.0 - x) * b - lnBeta) / (double) a;

    // Lentz's continued fraction
    double f = 1.0;
    double c = 1.0;
    double d = 1.0 - (a + b) * x / (a + 1);
    if (Math.abs(d) < 1e-30) {
      d = 1e-30;
    }
    d = 1.0 / d;
    f = d;

    for (int m = 1; m <= 200; m++) {
      int m2 = 2 * m;
      // Even step
      double numerator = (double) m * (b - m) * x / ((a + m2 - 1) * (a + m2));
      d = 1.0 + numerator * d;
      if (Math.abs(d) < 1e-30) {
        d = 1e-30;
      }
      c = 1.0 + numerator / c;
      if (Math.abs(c) < 1e-30) {
        c = 1e-30;
      }
      d = 1.0 / d;
      f *= d * c;

      // Odd step
      numerator = -(a + m) * (a + b + m) * x / ((a + m2) * (a + m2 + 1));
      d = 1.0 + numerator * d;
      if (Math.abs(d) < 1e-30) {
        d = 1e-30;
      }
      c = 1.0 + numerator / c;
      if (Math.abs(c) < 1e-30) {
        c = 1e-30;
      }
      d = 1.0 / d;
      double delta = d * c;
      f *= delta;
      if (Math.abs(delta - 1.0) < 1e-10) {
        break;
      }
    }

    return front * f;
  }

  /** Natural log of the gamma function (Stirling + reflection for small values). */
  static double lnGamma(double z) {
    if (z <= 0) {
      return Double.POSITIVE_INFINITY;
    }
    // Lanczos approximation for lnGamma
    double[] g = {
      76.18009172947146, -86.50532032941677, 24.01409824083091, -1.231739572450155,
      0.1208650973866179e-2, -0.5395239384953e-5
    };
    double x = z;
    double y = z;
    double tmp = x + 5.5;
    tmp -= (x + 0.5) * Math.log(tmp);
    double ser = 1.000000000190015;
    for (int j = 0; j < 6; j++) {
      ser += g[j] / ++y;
    }
    return -tmp + Math.log(2.5066282746310005 * ser / x);
  }
}
