package chc.idc;

import chc.changes.AtomicChangeDiffer;
import chc.changes.ClassSnapshot;
import chc.history.InterfaceStabilityCalculator;
import chc.history.Transaction;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * IDC &mdash; server volatility {@code v(d)}, the probability that {@code d}
 * changes its caller-visible interface in one maintenance period, estimated from history with
 * empirical-Bayes shrinkage:
 *
 * <pre>
 *   raw_d    = c_d / n_d
 *   p0       = &Sigma; c_e / &Sigma; n_e            over all e with n_e &gt; 0
 *   v_hat(d) = (c_d + &alpha; p0) / (n_d + &alpha;)   (posterior mean of Beta(&alpha;p0, &alpha;(1-p0)))
 * </pre>
 *
 * <p>The period is one commit touching {@code d} (the definition says "release transition"; this
 * codebase has no release model, and {@code k} already uses the commit as its unit).
 * {@code n_d} = transactions whose {@link Transaction#entities()} contain {@code d}; {@code
 * c_d} = those where {@link InterfaceStabilityCalculator#interfaceChanged} is true. Both are
 * exactly the denominator and numerator of {@code k}, so {@code raw_d == 1 - k(d)} for every {@code d}
 * with history &mdash; the two metrics cannot disagree on what an interface change is.
 *
 * <p>{@code p0} is {@code NaN} when no entity has history; every {@code vHat} is then {@code
 * NaN} too.
 */
public final class VolatilityTable {

  /** Shrinkage strength; "alpha = 10 is a reasonable default". */
  public static final double DEFAULT_ALPHA = 10.0;

  /** Where {@link #alpha()} came from &mdash; reported in the audit report as {@code idcPrior}. */
  public enum AlphaSource {
    /** Estimated from this table's own history by {@link #fitAlpha}. */
    FITTED,
    /** {@link #DEFAULT_ALPHA}, used as-is or as a fallback when a fit was attempted but degenerate. */
    DEFAULT,
    /** An explicit value supplied by the caller (e.g. {@code chc audit --idc-alpha}). */
    OVERRIDE;

    public String jsonName() {
      return name().toLowerCase(java.util.Locale.ROOT);
    }
  }

  /** {@code c_d} interface-changing commits out of {@code n_d} commits touching {@code d}. */
  public record Counts(int interfaceChanging, int touching) {
    public Counts {
      if (interfaceChanging < 0 || touching < interfaceChanging) {
        throw new IllegalArgumentException(
            "0 <= interfaceChanging <= touching violated: " + interfaceChanging + "/" + touching);
      }
    }
  }

  private static final Counts NONE = new Counts(0, 0);

  private final Map<String, Counts> counts;
  private final double alpha;
  private final AlphaSource alphaSource;
  private final double p0;

  private VolatilityTable(Map<String, Counts> counts, double alpha, AlphaSource alphaSource) {
    if (!(alpha > 0.0)) {
      throw new IllegalArgumentException("alpha must be > 0, was " + alpha);
    }
    Map<String, Counts> withHistory = new TreeMap<>();
    counts.forEach(
        (fqn, c) -> {
          if (c.touching() > 0) {
            withHistory.put(fqn, c);
          }
        });
    this.counts = Collections.unmodifiableMap(withHistory);
    this.alpha = alpha;
    this.alphaSource = alphaSource;
    this.p0 = entityMeanP0(counts);
  }

  /**
   * Shrinkage target {@code p0}: the <em>unweighted</em> mean of {@code c_d / n_d} over every
   * entity with history &mdash; a method-of-moments estimate of the Beta prior's mean {@code
   * E[v(d)]}, i.e. the volatility of a typical entity. The touch-weighted pooled rate
   * ({@link #pooledP0}) is what the definition literally says, but it is dominated by the
   * few heavily-touched, interface-churning servers: on Netty it sat at 0.129 while the median
   * historied entity's {@code v_hat} was 0.099, so every never-seen server (which falls back to
   * {@code p0}) out-ranked most known-stable ones inside a client's own edge list
   * {@code NaN} when nothing has history.
   */
  private static double entityMeanP0(Map<String, Counts> counts) {
    double sum = 0;
    int k = 0;
    for (Counts count : counts.values()) {
      if (count.touching() > 0) {
        sum += (double) count.interfaceChanging() / count.touching();
        k++;
      }
    }
    return k == 0 ? Double.NaN : sum / k;
  }

  /** Touch-weighted pooled rate; kept for the alpha fit's NaN guard. */
  private static double pooledP0(Map<String, Counts> counts) {
    long c = 0;
    long n = 0;
    for (Counts count : counts.values()) {
      c += count.interfaceChanging();
      n += count.touching();
    }
    return n == 0 ? Double.NaN : (double) c / n;
  }

  /** Builds the table from already-counted history (tests, or a caller with its own pass). */
  public static VolatilityTable fromCounts(Map<String, Counts> counts, double alpha) {
    return new VolatilityTable(counts, alpha, AlphaSource.OVERRIDE);
  }

  /** Builds the audit's default fitted table from a caller's accumulated history counts. */
  public static VolatilityTable fromCounts(Map<String, Counts> counts) {
    return tableFor(counts, null);
  }

  /** {@link #estimate(Path, java.util.List, double)} with {@link #DEFAULT_ALPHA}. */
  public static VolatilityTable estimate(Path repoPath, java.util.List<Transaction> history)
      throws IOException {
    return new VolatilityTable(computeCounts(repoPath, history), DEFAULT_ALPHA, AlphaSource.DEFAULT);
  }

  /**
   * One pass over history: each transaction's before/after snapshots are parsed once and every
   * class it touched is classified, in parallel across transactions ({@link
   * AtomicChangeDiffer#snapshotsFor} opens its own repository handle per call).
   */
  public static VolatilityTable estimate(
      Path repoPath, java.util.List<Transaction> history, double alpha) throws IOException {
    return new VolatilityTable(computeCounts(repoPath, history), alpha, AlphaSource.OVERRIDE);
  }

  /**
   * Same one pass as {@link #estimate(Path, java.util.List)}, but instead of {@link
   * #DEFAULT_ALPHA} fits &alpha; by the method of moments over the entities with {@code n_d
   * &ge; 2} (the beta-binomial overdispersion estimator of Fleiss &amp; Cuzick), falling back to
   * {@link #DEFAULT_ALPHA} when there is not enough evidence of overdispersion to fit (fewer
   * than two qualifying entities, or the between-entity spread does not exceed pure binomial
   * sampling noise). See {@link #fitAlpha} for the formula.
   */
  public static VolatilityTable estimateFitted(Path repoPath, java.util.List<Transaction> history)
      throws IOException {
    Map<String, Counts> counts = computeCounts(repoPath, history);
    AlphaFit fit = fitAlpha(counts, pooledP0(counts));
    return new VolatilityTable(counts, fit.alpha(), fit.source());
  }

  /** {@code full} over the whole history; {@code train} over a subset of it. */
  public record Pair(VolatilityTable full, VolatilityTable train) {}

  /**
   * {@link #estimate(Path, java.util.List, double)} (or {@link #estimateFitted} when {@code
   * idcAlpha} is null) over {@code history} and over {@code train} in one parallel pass, so each
   * commit's snapshots are parsed once. {@code train} must be a subset of {@code history} (same
   * instances, same order): it is matched by identity.
   */
  public static Pair estimateWithTrain(
      Path repoPath, List<Transaction> history, List<Transaction> train, Double idcAlpha)
      throws IOException {
    return estimateWithTrain(repoPath, history, train, idcAlpha, null);
  }

  /**
   * {@link #estimateWithTrain(Path, List, List, Double)} that reuses tallies the caller already
   * has. {@code precomputed} maps {@link Transaction#sha()} to a {@link #tallyOf} result; a
   * transaction without an entry (or a null map) is counted here from its snapshots. Precomputed
   * arrays are only read, never mutated, so they can be shared.
   */
  public static Pair estimateWithTrain(
      Path repoPath,
      List<Transaction> history,
      List<Transaction> train,
      Double idcAlpha,
      Map<String, Map<String, int[]>> precomputed)
      throws IOException {
    Set<Transaction> inTrain = Collections.newSetFromMap(new IdentityHashMap<>());
    inTrain.addAll(train);
    List<Map<String, int[]>> tallies;
    try {
      tallies =
          history.parallelStream()
              .collect(
                  () -> List.<Map<String, int[]>>of(new LinkedHashMap<>(), new LinkedHashMap<>()),
                  (acc, transaction) -> {
                    Map<String, int[]> pre =
                        precomputed == null ? null : precomputed.get(transaction.sha());
                    Map<String, int[]> one =
                        pre != null ? pre : countOne(repoPath, transaction);
                    mergeInto(acc.get(0), one);
                    if (inTrain.contains(transaction)) {
                      mergeInto(acc.get(1), one);
                    }
                  },
                  (left, right) -> {
                    mergeInto(left.get(0), right.get(0));
                    mergeInto(left.get(1), right.get(1));
                  });
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    return new Pair(
        tableFor(toCounts(tallies.get(0)), idcAlpha), tableFor(toCounts(tallies.get(1)), idcAlpha));
  }

  private static VolatilityTable tableFor(Map<String, Counts> counts, Double idcAlpha) {
    if (idcAlpha != null) {
      return new VolatilityTable(counts, idcAlpha, AlphaSource.OVERRIDE);
    }
    AlphaFit fit = fitAlpha(counts, pooledP0(counts));
    return new VolatilityTable(counts, fit.alpha(), fit.source());
  }

  private static Map<String, Counts> computeCounts(
      Path repoPath, java.util.List<Transaction> history) throws IOException {
    Map<String, int[]> tallies;
    try {
      tallies =
          history.parallelStream()
              .map(transaction -> countOne(repoPath, transaction))
              .collect(LinkedHashMap::new, VolatilityTable::mergeInto, VolatilityTable::mergeInto);
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    return toCounts(tallies);
  }

  private static Map<String, Counts> toCounts(Map<String, int[]> tallies) {
    Map<String, Counts> counts = new LinkedHashMap<>();
    tallies.forEach((fqn, t) -> counts.put(fqn, new Counts(t[0], t[1])));
    return counts;
  }

  record AlphaFit(double alpha, AlphaSource source) {}

  /**
   * Beta-binomial method-of-moments fit (Fleiss &amp; Cuzick 1979's ANOVA-type intraclass
   * correlation estimator, generalized to unequal {@code n_d}): restricted to entities with
   * {@code n_d &ge; 2} (a single-trial entity carries no within-entity variance to compare
   * against). Let {@code k} be that entity count, {@code p_hat(d) = c_d / n_d}, and {@code
   * p0_subset} the pooled rate <em>over that same subset</em> (the ANOVA identity {@code
   * &Sigma; n_d (p_hat(d) - p̄)&sup2;} is only a valid sum of squares when {@code p̄} is the
   * weighted mean of the group it sums over &mdash; pooling {@code p0} across entities the sum
   * excludes, e.g. {@code n_d = 1} single-touch classes, biases {@code MSB} and therefore
   * {@code alpha}):
   *
   * <pre>
   *   MSB = &Sigma; n_d (p_hat(d) - p0_subset)&sup2; / (k - 1)      (between-entity spread)
   *   MSW = &Sigma; n_d p_hat(d)(1 - p_hat(d)) / (&Sigma; n_d - k)   (pure binomial sampling noise)
   *   n0  = (&Sigma; n_d - &Sigma; n_d&sup2; / &Sigma; n_d) / (k - 1)
   *   rho = (MSB - MSW) / (MSB + (n0 - 1) MSW)                     (intraclass correlation)
   *   alpha = (1 - rho) / rho                                      (= a + b of the Beta prior)
   * </pre>
   *
   * <p>{@code MSB &le; MSW} means the observed spread across entities is no more than pure
   * sampling noise would produce on its own &mdash; there is no overdispersion evidence to fit
   * against, and any {@code alpha} the algebra produces would be an artifact, not a fit. Every
   * other degenerate case ({@code k &lt; 2}, a non-positive denominator, {@code rho} outside
   * {@code (0, 1)}, or a non-finite result) falls back the same way.
   *
   * @param p0 the table's pooled shrinkage target (over all entities, including {@code n_d = 1})
   *     &mdash; used only to detect the {@code n = 0} degenerate case; the fit itself pools its
   *     own {@code p0_subset} from the {@code n_d &ge; 2} population it sums over.
   */
  static AlphaFit fitAlpha(Map<String, Counts> counts, double p0) {
    if (Double.isNaN(p0)) {
      return new AlphaFit(DEFAULT_ALPHA, AlphaSource.DEFAULT);
    }
    List<Counts> subset = counts.values().stream().filter(c -> c.touching() >= 2).toList();
    int k = subset.size();
    if (k < 2) {
      return new AlphaFit(DEFAULT_ALPHA, AlphaSource.DEFAULT);
    }
    double sumN = 0;
    double sumC = 0;
    double sumN2 = 0;
    for (Counts c : subset) {
      double n = c.touching();
      sumN += n;
      sumC += c.interfaceChanging();
      sumN2 += n * n;
    }
    double p0Subset = sumC / sumN;
    double msbNumerator = 0;
    double mswNumerator = 0;
    for (Counts c : subset) {
      double n = c.touching();
      double pHat = c.interfaceChanging() / n;
      double residual = pHat - p0Subset;
      msbNumerator += n * residual * residual;
      mswNumerator += n * pHat * (1 - pHat);
    }
    double msb = msbNumerator / (k - 1);
    double mswDenominator = sumN - k;
    if (!(mswDenominator > 0)) {
      return new AlphaFit(DEFAULT_ALPHA, AlphaSource.DEFAULT);
    }
    double msw = mswNumerator / mswDenominator;
    if (!(msb > msw)) {
      return new AlphaFit(DEFAULT_ALPHA, AlphaSource.DEFAULT);
    }
    double n0 = (sumN - sumN2 / sumN) / (k - 1);
    double rhoDenominator = msb + (n0 - 1) * msw;
    if (!(rhoDenominator > 0)) {
      return new AlphaFit(DEFAULT_ALPHA, AlphaSource.DEFAULT);
    }
    double rho = (msb - msw) / rhoDenominator;
    if (!(rho > 0) || !(rho < 1)) {
      return new AlphaFit(DEFAULT_ALPHA, AlphaSource.DEFAULT);
    }
    double alpha = (1 - rho) / rho;
    if (!(alpha > 0) || !Double.isFinite(alpha)) {
      return new AlphaFit(DEFAULT_ALPHA, AlphaSource.DEFAULT);
    }
    return new AlphaFit(alpha, AlphaSource.FITTED);
  }

  private static Map<String, int[]> countOne(Path repoPath, Transaction transaction) {
    AtomicChangeDiffer.Snapshots snapshots;
    try {
      snapshots = AtomicChangeDiffer.snapshotsFor(repoPath, transaction);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return tallyOf(transaction, snapshots);
  }

  /**
   * One transaction's per-entity tally {@code fqn -> {c, n}} from its already-parsed snapshots.
   * Pure: no I/O, so a caller holding the snapshots (see {@link
   * AtomicChangeDiffer#withSnapshotObserver}) can keep just this small map and drop the ASTs.
   */
  public static Map<String, int[]> tallyOf(
      Transaction transaction, AtomicChangeDiffer.Snapshots snapshots) {
    Map<String, int[]> tally = new LinkedHashMap<>();
    for (String fqn : transaction.entities()) {
      ClassSnapshot before = snapshots.oldByFqn().get(fqn);
      ClassSnapshot after = snapshots.newByFqn().get(fqn);
      if (before == null && after != null) {
        // Pure ADD (unpaired with any prior state): not a maintenance period, excluded from
        // both c_d and n_d — shared with InterfaceStabilityCalculator#k.
        continue;
      }
      int changed = InterfaceStabilityCalculator.interfaceChanged(before, after) ? 1 : 0;
      tally.put(fqn, new int[] {changed, 1});
    }
    return tally;
  }

  private static void mergeInto(Map<String, int[]> into, Map<String, int[]> one) {
    one.forEach(
        (fqn, t) -> {
          int[] acc = into.computeIfAbsent(fqn, k -> new int[2]);
          acc[0] += t[0];
          acc[1] += t[1];
        });
  }

  public double alpha() {
    return alpha;
  }

  /** Where {@link #alpha()} came from: fitted, {@link #DEFAULT_ALPHA}, or caller-supplied. */
  public AlphaSource alphaSource() {
    return alphaSource;
  }

  /** Pooled prior; {@code NaN} when no entity has history. */
  public double p0() {
    return p0;
  }

  /** Entities with {@code n_d > 0}, sorted. */
  public Set<String> servers() {
    return counts.keySet();
  }

  public int interfaceChanging(String fqn) {
    return counts.getOrDefault(fqn, NONE).interfaceChanging();
  }

  public int touching(String fqn) {
    return counts.getOrDefault(fqn, NONE).touching();
  }

  /** {@code c_d / n_d}; {@code NaN} when {@code n_d = 0}. */
  public double raw(String fqn) {
    Counts c = counts.getOrDefault(fqn, NONE);
    return c.touching() == 0 ? Double.NaN : (double) c.interfaceChanging() / c.touching();
  }

  /** {@code v_hat(d) = (c_d + alpha p0) / (n_d + alpha)}; equals {@code p0} when {@code n_d = 0}. */
  public double vHat(String fqn) {
    Counts c = counts.getOrDefault(fqn, NONE);
    return (c.interfaceChanging() + alpha * p0) / (c.touching() + alpha);
  }
}
