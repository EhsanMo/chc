package chc.validate;

import chc.classmetrics.ClassMetrics;
import chc.classmetrics.ClassMetricsCalculator;
import chc.history.HistoryExtractor;
import chc.history.InterfaceStabilityCalculator;
import chc.history.Transaction;
import chc.idc.IdcCalculator;
import chc.idc.IdcScore;
import chc.idc.Kappa;
import chc.idc.VolatilityTable;
import chc.patterns.PatternInstance;
import chc.sgc.PatternUpgrade;
import chc.sgc.SgcCalculator;
import chc.sgc.SgcEdge;
import chc.sgc.SgcProfile;
import chc.sgc.Stability;
import chc.propagation.CoChangeJoiner;
import chc.propagation.CommitClassification;
import chc.propagation.PropagationMatrix;
import chc.score.AnalysisReport;
import chc.score.PairScore;
import chc.score.RepoScorer;
import chc.structure.DependencyKind;
import chc.structure.PairKey;
import chc.structure.PairMetrics;
import chc.structure.StructuralGraphBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import org.eclipse.jgit.api.errors.GitAPIException;

/**
 * The full scorecard: every predictor scored against the co-change ground truth (headline
 * exposure rate and {@code coChangeTruth() &gt; 0} co-change label, the same pair of targets
 * {@link SlocBaselineComparator} already scores against). It adds three extensions:
 * {@code AUC|SLOC} residualization ({@link Statistics#residualize}), per-predictor
 * &Delta;-stability across {@link CoChangeJoiner#DEFAULT_DELTA_WINDOWS}, and a documented verdict
 * classification.
 *
 * <p>Several rows are deliberately not scored as separate entries here, because each is either
 * numerically identical to a scored row or excluded by design. The 18 Briand roll-ups and the
 * IH/NIH split are numerically degenerate re-labelings of already-scored CA/CM/MM/ICP in this
 * Java-only, {@code RelationshipKind.OTHER}-dominated codebase. Fan-in and fan-out duplicate
 * {@code ce}/{@code ca}; PDS is a deterministic transform of {@code instabilityFactor()}; the
 * {@code uses()} relation is the population-defining gate, not a scored predictor; {@code k} is an
 * input to CDBC; and {@code RFC} is excluded per {@link ClassMetrics}'s own Javadoc ("reported,
 * never scored").
 *
 * <p>{@code precisionAtThreshold}/{@code recallAtThreshold} are {@code null} for every row. The
 * metric catalogue publishes exactly one numeric threshold (Mo et al.'s co-change &ge; 4, already
 * consumed by the hotspot detection), and it is not a per-pair continuous predictor scored in this
 * framework.
 */
public final class ScorecardBuilder {

  /** Below this many scored pairs, a verdict is not trustworthy &mdash; this tool's own floor. */
  static final int MIN_N = 10;

  /** {@code |auc - 0.5|} under this margin is treated as no better than chance. */
  static final double NO_SIGNAL_MARGIN = 0.05;

  /** {@code adjustedAuc} below this is too weak to call predictive, even if excess survives. */
  static final double SIZE_CONFOUND_FLOOR = 0.55;

  /**
   * SLOC AUC outside this band triggers a calibration WARN — the size baseline itself is
   * broken and "we beat SLOC" is not a supported claim.
   */
  static final double SLOC_CALIBRATION_LOW = 0.55;
  static final double SLOC_CALIBRATION_HIGH = 0.75;

  private PatternUpgrade patternUpgrade = PatternUpgrade.from(List.of());

  /**
   * Supplies the detected GoF instances that {@code sgcEdgeGradePat} uses to cap grades. Callers
   * that omit this get an empty upgrade, so {@code sgcEdgeGradePat} equals {@code sgcEdgeGrade},
   * the honest reading when no patterns were detected. It is passed in rather than detected here,
   * because {@code PatternDetector.detect} re-parses the whole repo and {@code chc audit} has
   * already paid for that once.
   */
  public ScorecardBuilder withPatterns(Collection<PatternInstance> patterns) {
    this.patternUpgrade = PatternUpgrade.from(patterns);
    return this;
  }

  public Scorecard build(Path root) throws IOException, GitAPIException {
    List<PairMetrics> allPairs = new StructuralGraphBuilder().build(root);
    AnalysisReport report = new RepoScorer().analyze(root);
    List<ClassMetrics> classMetrics = new ClassMetricsCalculator().build(root, allPairs);
    List<Transaction> transactions = new HistoryExtractor().extract(root);
    return build(root, allPairs, report, classMetrics, transactions);
  }

  /**
   * Same as {@link #build(Path)}, but takes the structural graph, pair-score analysis, class
   * metrics, and commit history as already-computed inputs instead of recomputing them — for
   * callers (like {@code chc audit}) that already ran these passes for other sections of the
   * same report. Estimates its own {@link VolatilityTable} from {@code transactions}; callers
   * that already computed one should use {@link #build(Path, List, AnalysisReport, List, List,
   * VolatilityTable)} instead.
   */
  public Scorecard build(
      Path root,
      List<PairMetrics> allPairs,
      AnalysisReport report,
      List<ClassMetrics> classMetrics,
      List<Transaction> transactions)
      throws IOException {
    return build(root, allPairs, report, classMetrics, transactions,
        VolatilityTable.estimate(root, transactions));
  }

  /**
   * Same as {@link #build(Path, List, AnalysisReport, List, List)}, but takes an
   * already-estimated {@link VolatilityTable} instead of recomputing it — for {@code chc audit},
   * which needs the same table for its IDC report section.
   */
  public Scorecard build(
      Path root,
      List<PairMetrics> allPairs,
      AnalysisReport report,
      List<ClassMetrics> classMetrics,
      List<Transaction> transactions,
      VolatilityTable volatility)
      throws IOException {
    List<PairMetrics> pairs = allPairs.stream().filter(PairMetrics::uses).toList();

    Map<PairKey, PairScore> scoresByKey = new LinkedHashMap<>();
    for (PairScore score : report.pairScores()) {
      scoresByKey.put(score.key(), score);
    }

    Map<String, ClassMetrics> classByFqn = new LinkedHashMap<>();
    for (ClassMetrics cm : classMetrics) {
      classByFqn.put(cm.classFqn(), cm);
    }

    Map<String, Integer> sloc = new SlocCounter().count(root);

    IdcCalculator idcCalculator = new IdcCalculator(Kappa.DEFAULT);
    Map<String, IdcScore> idcByFqn = new LinkedHashMap<>();
    for (IdcScore s : idcCalculator.computeFromPairs(allPairs, volatility)) {
      idcByFqn.put(s.clientFqn(), s);
    }
    SgcCalculator sgcCalculator = new SgcCalculator(Stability.INTERFACE);
    Map<String, SgcProfile> sgcByFqn = new LinkedHashMap<>();
    for (SgcProfile p : sgcCalculator.computeFromPairs(allPairs, classByFqn)) {
      sgcByFqn.put(p.clientFqn(), p);
    }

    List<Row> rows = new ArrayList<>();
    for (PairMetrics pm : pairs) {
      PairScore score = scoresByKey.get(pm.key());
      if (score == null || score.headline() == null || score.headline().total() == 0) {
        continue;
      }
      Integer serverSloc = sloc.get(pm.key().server());
      if (serverSloc == null) {
        continue;
      }
      double k = kFromVolatility(volatility, pm.key().server());
      rows.add(
          new Row(
              pm, score, serverSloc, k, classByFqn.get(pm.key().server()),
              idcByFqn.get(pm.key().client()), idcByFqn.get(pm.key().server()),
              sgcByFqn.get(pm.key().client())));
    }

    return buildEntries(rows, idcCalculator, volatility, sgcCalculator);
  }

  /**
   * The temporal holdout: the same rows and verdict rules as {@link #build}, but every
   * history-derived input &mdash; the {@link VolatilityTable} (and so {@code k}, IDC,
   * {@code idcShield}/{@code idcDecoupling}/{@code idcAbsorbed}) &mdash; is estimated from
   * {@link TemporalSplit#train()} only, and the {@code coChangeTruth() &gt; 0} co-change label is
   * drawn from {@link TemporalSplit#test()} transactions only. A pair scores {@code n = 0} (not
   * skipped &mdash; {@link ScorecardEntry} reports {@code INSUFFICIENT_EVIDENCE} rather than
   * silently omitting a row) whenever it has no edge-gated server commit at or after
   * {@link TemporalSplit#cutTime()}. This includes every pair when the report carries no per-pair
   * gated commits.
   *
   * <p>Structural inputs that are not history-derived &mdash; {@code allPairs}, {@code classMetrics},
   * SLOC &mdash; describe the repo's current tree, not a point in time, and are reused as-is: they
   * carry no co-change information for the label to leak from.
   */
  public Scorecard buildHoldout(
      Path root,
      List<PairMetrics> allPairs,
      AnalysisReport report,
      List<ClassMetrics> classMetrics,
      TemporalSplit split)
      throws IOException {
    return buildHoldout(
        root, allPairs, report, classMetrics, split, VolatilityTable.estimate(root, split.train()));
  }

  /**
   * Same as {@link #buildHoldout(Path, List, AnalysisReport, List, TemporalSplit)}, but takes an
   * already-estimated {@link VolatilityTable} for the training window instead of recomputing it
   * with {@link VolatilityTable#DEFAULT_ALPHA} &mdash; for {@code chc audit --idc-alpha}, which
   * needs the training-window table built with the same &alpha; selection (fitted or overridden)
   * as the in-sample scorecard's.
   */
  public Scorecard buildHoldout(
      Path root,
      List<PairMetrics> allPairs,
      AnalysisReport report,
      List<ClassMetrics> classMetrics,
      TemporalSplit split,
      VolatilityTable trainVolatility)
      throws IOException {
    return buildHoldout(root, allPairs, report, classMetrics, split, trainVolatility, null);
  }

  /**
   * Same as {@link #buildHoldout(Path, List, AnalysisReport, List, TemporalSplit,
   * VolatilityTable)}, but the test-window label is also capped below {@code testEndExclusive}
   * (or unbounded above when {@code null}). It is used for the exit-test 3-way split, where the
   * calibration step's test window is {@code t1..t2} and must not see co-changes from the
   * {@code t2..end} evaluation window it will itself be scored against. Scoring the unbounded
   * {@code t1..end} label there would let the calibration AUC see its own evaluation window, the
   * same leak already ruled out for structural metrics.
   */
  public Scorecard buildHoldout(
      Path root,
      List<PairMetrics> allPairs,
      AnalysisReport report,
      List<ClassMetrics> classMetrics,
      TemporalSplit split,
      VolatilityTable trainVolatility,
      Instant testEndExclusive)
      throws IOException {
    List<PairMetrics> pairs = allPairs.stream().filter(PairMetrics::uses).toList();

    Map<String, ClassMetrics> classByFqn = new LinkedHashMap<>();
    for (ClassMetrics cm : classMetrics) {
      classByFqn.put(cm.classFqn(), cm);
    }

    Map<String, Integer> sloc = new SlocCounter().count(root);

    IdcCalculator idcCalculator = new IdcCalculator(Kappa.DEFAULT);
    Map<String, IdcScore> idcByFqn = new LinkedHashMap<>();
    for (IdcScore s : idcCalculator.computeFromPairs(allPairs, trainVolatility)) {
      idcByFqn.put(s.clientFqn(), s);
    }
    SgcCalculator sgcCalculator = new SgcCalculator(Stability.INTERFACE);
    Map<String, SgcProfile> sgcByFqn = new LinkedHashMap<>();
    for (SgcProfile p : sgcCalculator.computeFromPairs(allPairs, classByFqn)) {
      sgcByFqn.put(p.clientFqn(), p);
    }

    CoChangeJoiner joiner = new CoChangeJoiner();
    List<Row> rows = new ArrayList<>();
    // An empty training window makes the volatility table (and everything derived from it: IDC,
    // k, decoupling) degenerate rather than merely sparse. Statistics.rank's NaN handling is not
    // a total order, so degenerate columns can rank as if they carried real signal instead of
    // collapsing to n=0. Scoring nothing here is the honest answer, not a missing feature: the
    // in-sample scorecard never faces this because it is never asked to train on zero history.
    if (split.cutTime() != null && !split.train().isEmpty()) {
      // Co-change truth must come from the same filtered population the in-sample scorecard's
      // labels come from (RepoScorer.analyze), not raw HistoryExtractor output. Otherwise a commit
      // the rest of the tool would never count as a co-change (a merge, a first-year commit, a
      // generated or mass-migration commit) could still flip a holdout label.
      List<Transaction> testSurvivors =
          testWindowSurvivors(report, split.cutTime(), testEndExclusive);
      for (PairMetrics pm : pairs) {
        List<CommitClassification> gated = report.gatedCommitsByPair().get(pm.key());
        if (gated == null) {
          continue;
        }
        List<CommitClassification> testGated =
            gated.stream()
                .filter(c -> !c.commitTime().isBefore(split.cutTime()))
                .filter(c -> testEndExclusive == null || c.commitTime().isBefore(testEndExclusive))
                .toList();
        if (testGated.isEmpty()) {
          continue;
        }
        Map<Duration, PropagationMatrix> matrices =
            joiner.join(pm.key(), testGated, testSurvivors, CoChangeJoiner.DEFAULT_DELTA_WINDOWS);
        PropagationMatrix headline = matrices.get(RepoScorer.HEADLINE_WINDOW);
        if (headline == null || headline.total() == 0) {
          continue;
        }
        Integer serverSloc = sloc.get(pm.key().server());
        if (serverSloc == null) {
          continue;
        }
        double k = kFromVolatility(trainVolatility, pm.key().server());
        rows.add(
            new Row(
                pm, holdoutPairScore(pm.key(), matrices), serverSloc, k,
                classByFqn.get(pm.key().server()), idcByFqn.get(pm.key().client()),
                idcByFqn.get(pm.key().server()), sgcByFqn.get(pm.key().client())));
      }
    }

    return buildEntries(rows, idcCalculator, trainVolatility, sgcCalculator);
  }

  /**
   * The filtered (merge/first-year/large-entity/large-class/generated-message) commits at or after
   * {@code cutTime} &mdash; the same population the in-sample scorecard's co-change labels are drawn
   * from ({@link chc.score.RepoScorer#analyze}'s {@code survivors}), restricted to the test window.
   * Package-private so {@code buildHoldout}'s label source can be asserted on directly, without
   * needing enough scored pairs to make the difference show up in an AUC (see
   * {@code ScorecardBuilderTest#holdoutCoChangeLabelIgnoresCommitsFilterStackWouldHaveDropped}).
   */
  static List<Transaction> testWindowSurvivors(AnalysisReport report, Instant cutTime) {
    return testWindowSurvivors(report, cutTime, null);
  }

  /** Same as {@link #testWindowSurvivors(AnalysisReport, Instant)}, capped below {@code endExclusive}
   * (or unbounded above, as before, when {@code null}) &mdash; see the bounded {@code buildHoldout}
   * overload this backs. */
  static List<Transaction> testWindowSurvivors(
      AnalysisReport report, Instant cutTime, Instant endExclusive) {
    return report.historySummary().survivors().stream()
        .filter(t -> !t.commitTime().isBefore(cutTime))
        .filter(t -> endExclusive == null || t.commitTime().isBefore(endExclusive))
        .toList();
  }

  /**
   * A {@link PairScore} carrying only what {@link #buildEntries} reads from it ({@link
   * PairScore#headline()}, {@link PairScore#matrices()}) &mdash; every other field is this
   * class's own internal plumbing for the in-sample path and plays no part in scoring, so a
   * holdout row leaves it at a harmless placeholder rather than re-deriving values {@link
   * #buildHoldout} has no honest test-window source for (support/confidence/reaction-lag/null
   * model/ripple split all describe the *whole* filtered history, not a single time window).
   */
  private static PairScore holdoutPairScore(PairKey key, Map<Duration, PropagationMatrix> matrices) {
    return new PairScore(
        key, matrices, RepoScorer.HEADLINE_WINDOW, 0, 0.0, 0.0, 0, 0.0, null, 0, 0, 0, null, null,
        null, 0.0, 0.0, 0.0, 0.0, null, null, null, null);
  }

  private Scorecard buildEntries(
      List<Row> rows, IdcCalculator idcCalculator, VolatilityTable volatility,
      SgcCalculator sgcCalculator) {
    List<ScorecardEntry> entries = new ArrayList<>();
    entries.add(score("usedApiSurfaceSize", rows, r -> (double) r.pair.usedApiSurface().size()));
    entries.add(score("implAccessRatio", rows, r -> r.pair.implAccessRatio()));
    entries.add(score("clientMethodCount", rows, r -> (double) r.pair.clientMethodCount()));
    entries.add(score("sumImplAlpha", rows, r -> r.pair.sumImplAlpha()));
    entries.add(score("sumIfaceAlpha", rows, r -> r.pair.sumIfaceAlpha()));
    entries.add(score("attributeReferenceCount", rows, r -> (double) r.pair.attributeReferenceCount()));
    entries.add(score("methodInvocationCount", rows, r -> (double) r.pair.methodInvocationCount()));
    entries.add(score("methodSitePairs", rows, r -> (double) r.pair.methodSitePairs().size()));
    entries.add(score("cdbc", rows, r -> r.pair.cdbc(r.k)));
    entries.add(score("icpWeight", rows, r -> (double) r.pair.icpWeight()));
    entries.add(score("mpc", rows, r -> (double) r.pair.mpc()));
    entries.add(score("dac", rows, r -> (double) r.pair.dac()));
    entries.add(score("dacPrime", rows, r -> r.pair.dacPrime() ? 1.0 : 0.0));
    entries.add(score("instabilityFactor", rows, r -> r.pair.instabilityFactor()));
    entries.add(score("cocc", rows, r -> r.pair.cocc()));
    entries.add(score("sloc", rows, r -> (double) r.sloc));
    entries.add(
        score(
            "idcEdgeRisk",
            rows,
            r -> idcCalculator.edgeRisk(IdcCalculator.Edge.of(r.pair), volatility)));
    entries.add(score("idc", rows, r -> r.client.idc()));
    entries.add(score("idcUnweighted", rows, r -> r.client.idcUnweighted()));
    entries.add(score("idcShield", rows, r -> r.client.shield()));
    entries.add(score("idcDecoupling", rows, r -> r.client.decoupling()));
    entries.add(score("idcAbsorbed", rows, r -> r.server.absorbed()));
    entries.add(score("idcUsage", rows, r -> r.client.idcUsage()));
    entries.add(score("idcNet", rows, r -> r.client.net()));
    // Structural (idcNet) x conceptual (cocc) combo, testing whether Poshyvanyk 2009's
    // "combining conceptual and structural coupling beats either alone" finding holds here too,
    // now that cocc's earlier lead has been confirmed non-circular.
    entries.add(score("idcNetXCocc", rows, r -> r.client.net() * r.pair.cocc()));
    // SGC: Moradi (2014)'s three-axis grade (relation × design stability ×
    // interface-vs-implementation access), no history. Edge grade is ordinal 1..5; the client
    // rows are order-preserving profile summaries, never a sum. Row.classMetrics is the SERVER's,
    // which is exactly the stability input the edge grade needs.
    entries.add(
        score(
            "sgcEdgeGrade",
            rows,
            r -> (double) sgcCalculator.edgeGrade(SgcEdge.of(r.pair, r.classMetrics))));
    // Moradi (2014) table 8.3's pattern upgrade — a server in a shielding pattern's
    // front-facing role caps the edge grade (Math.min, never worsens). Kept as a SECOND row
    // beside the unmodified sgcEdgeGrade so the two are comparable within one audit.
    entries.add(
        score(
            "sgcEdgeGradePat",
            rows,
            r ->
                (double)
                    patternUpgrade.upgrade(
                        sgcCalculator.edgeGrade(SgcEdge.of(r.pair, r.classMetrics)),
                        r.pair.key().server())));
    entries.add(
        score(
            "sgcEdgeUsage",
            rows,
            r -> sgcCalculator.edgeUsage(SgcEdge.of(r.pair, r.classMetrics))));
    entries.add(score("sgcMeanGrade", rows, r -> r.sgcClient.meanGrade()));
    entries.add(score("sgcUnstableShare", rows, r -> r.sgcClient.unstableShare()));
    entries.add(score("sgcSevereShare", rows, r -> r.sgcClient.severeShare()));

    for (DependencyKind kind : DependencyKind.values()) {
      entries.add(
          score(
              "dependencyKind:" + kind,
              rows,
              r -> r.pair.dependencyKinds().contains(kind) ? 1.0 : 0.0));
    }

    List<Row> classRows = rows.stream().filter(r -> r.classMetrics != null).toList();
    entries.add(score("cbo", classRows, r -> (double) r.classMetrics.cbo()));
    entries.add(score("cboPrime", classRows, r -> (double) r.classMetrics.cboPrime()));
    entries.add(score("ce", classRows, r -> (double) r.classMetrics.ce()));
    entries.add(score("ca", classRows, r -> (double) r.classMetrics.ca()));
    entries.add(score("instability", classRows, r -> r.classMetrics.instability()));
    entries.add(score("dlre", classRows, r -> r.classMetrics.dlre()));
    entries.add(score("ds", classRows, r -> r.classMetrics.ds()));
    entries.add(score("lcom", classRows, r -> (double) r.classMetrics.lcom()));
    entries.add(score("wmc", classRows, r -> (double) r.classMetrics.wmc()));
    entries.add(score("wmc_cc", classRows, r -> (double) r.classMetrics.wmc_cc()));
    entries.add(score("d", classRows, r -> r.classMetrics.d()));
    entries.add(score("noc", classRows, r -> (double) r.classMetrics.noc()));
    entries.add(score("dit", classRows, r -> (double) r.classMetrics.dit()));
    entries.add(score("abstractness", classRows, r -> (double) r.classMetrics.abstractness().ordinal()));
    entries.add(score("publicApiSurface", classRows, r -> (double) r.classMetrics.publicApiSurface()));

    return new Scorecard(entries);
  }

  /**
   * {@code k(s)} derived from the already-built {@link VolatilityTable} instead of its own
   * per-server history pass ({@code raw_d == 1 - k(d)} by construction, see {@link
   * VolatilityTable}'s class doc). {@code touching == 0} mirrors {@link
   * InterfaceStabilityCalculator#k}'s absence-of-evidence default: assume stable.
   */
  static double kFromVolatility(VolatilityTable volatility, String classFqn) {
    return volatility.touching(classFqn) == 0 ? 1.0 : 1.0 - volatility.raw(classFqn);
  }

  /**
   * The ground-truth label is {@code coChangeTruth() > 0} — whether the client
   * co-changed within Δ at all, independent of {@code Visibility}. The older {@code tp() > 0}
   * label conflated "co-changed" with "classified EXPOSING", and EXPOSING is itself derived from
   * {@code usedApiSurfaceSize}/{@code implAccessRatio} ({@link chc.propagation.ChangeClassifier}) —
   * so any predictor correlated with UAS got a circular assist against those two rows. {@code
   * coChangeTruth} carries no structural classification, only git history (see {@link
   * chc.propagation.PropagationMatrix}'s class doc).
   */
  private ScorecardEntry score(String name, List<Row> rows, ToDoubleFunction<Row> extractor) {
    double[] values = rows.stream().mapToDouble(extractor::applyAsDouble).toArray();
    double[] exposureRate =
        rows.stream()
            .mapToDouble(r -> { Double v = r.score.headline().exposureRate(); return v != null ? v : 0.0; })
            .toArray();
    double[] slocValues = rows.stream().mapToDouble(r -> (double) r.sloc).toArray();
    boolean[] label = new boolean[rows.size()];
    for (int i = 0; i < rows.size(); i++) {
      label[i] = rows.get(i).score.headline().coChangeTruth() > 0;
    }

    double rho = Statistics.spearman(values, exposureRate);
    double auc = Statistics.auc(values, label);
    int direction = Double.isNaN(auc) ? 1 : (auc < 0.5 ? -1 : 1);

    // SLOC self-row: aucGivenSloc is null (no circular residualization)
    Double aucGivenSloc;
    if ("sloc".equals(name)) {
      aucGivenSloc = null;
    } else {
      double[] rankedValues = Statistics.rank(values);
      double[] rankedSloc = Statistics.rank(slocValues);
      aucGivenSloc = Statistics.auc(Statistics.residualize(rankedValues, rankedSloc), label);
    }

    double deltaStability = deltaStability(rows, values);
    int n = rows.size();

    return new ScorecardEntry(
        name, rho, auc, direction, aucGivenSloc, null, null, deltaStability, n,
        classify(n, auc, aucGivenSloc));
  }

  private double deltaStability(List<Row> rows, double[] values) {
    double min = Double.POSITIVE_INFINITY;
    double max = Double.NEGATIVE_INFINITY;
    int validWindows = 0;
    for (Duration window : CoChangeJoiner.DEFAULT_DELTA_WINDOWS) {
      boolean[] windowLabel = new boolean[rows.size()];
      boolean anyMissing = false;
      for (int i = 0; i < rows.size(); i++) {
        PropagationMatrix matrix = rows.get(i).score.matrices().get(window);
        if (matrix == null) {
          anyMissing = true;
          break;
        }
        windowLabel[i] = matrix.coChangeTruth() > 0;
      }
      if (anyMissing) {
        continue;
      }
      double windowAuc = Statistics.auc(values, windowLabel);
      if (Double.isNaN(windowAuc)) {
        continue;
      }
      validWindows++;
      min = Math.min(min, windowAuc);
      max = Math.max(max, windowAuc);
    }
    return validWindows < 2 ? Double.NaN : Math.max(0.0, 1.0 - (max - min));
  }

  private Verdict classify(int n, double auc, Double aucGivenSloc) {
    if (n < MIN_N || Double.isNaN(auc)) {
      return Verdict.INSUFFICIENT_EVIDENCE;
    }
    if (Math.abs(auc - 0.5) < NO_SIGNAL_MARGIN) {
      return Verdict.NO_SIGNAL;
    }
    int direction = auc < 0.5 ? -1 : 1;
    double adjustedAuc = direction < 0 ? 1.0 - auc : auc;
    double excess = adjustedAuc - 0.5;
    if (aucGivenSloc == null || Double.isNaN(aucGivenSloc)) {
      return Verdict.SIZE_CONFOUNDED;
    }
    double residualAuc = direction < 0 ? 1.0 - aucGivenSloc : aucGivenSloc;
    double residualExcess = residualAuc - 0.5;
    if (residualExcess < 0.5 * excess || residualAuc < SIZE_CONFOUND_FLOOR) {
      return Verdict.SIZE_CONFOUNDED;
    }
    return Verdict.PREDICTIVE;
  }

  /**
   * One scored pair. {@code classMetrics} joins on the SERVER (class-level metrics describe
   * {@code s}). {@code client} is the odd one out: IDC is a per-client sum over all of a
   * client's outgoing edges, so it joins on {@code pair.key().client()} instead —
   * every row sharing a client gets the same {@code idc}/{@code idcUnweighted}/{@code
   * idcShield}/{@code idcDecoupling} value, the way every row sharing a server already gets
   * the same {@code classMetrics}/{@code k}. {@code server} is the same table read from the
   * server's side, for {@code idcAbsorbed} — the one IDC quantity that describes {@code s}.
   * {@code sgcClient} is the client's SGC profile, client-joined like {@code client}.
   */
  private record Row(
      PairMetrics pair, PairScore score, int sloc, double k, ClassMetrics classMetrics,
      IdcScore client, IdcScore server, SgcProfile sgcClient) {}
}
