package chc.exittest;

import chc.classmetrics.ClassMetrics;
import chc.classmetrics.ClassMetricsCalculator;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import chc.idc.VolatilityTable;
import chc.rank.CalibratedRanker;
import chc.rank.CalibrationCard;
import chc.rank.RankStatus;
import chc.rank.Ranking;
import chc.score.AnalysisReport;
import chc.score.RepoScorer;
import chc.structure.PairKey;
import chc.structure.PairMetrics;
import chc.structure.StructuralGraphBuilder;
import chc.validate.ScorecardBuilder;
import chc.validate.SlocCounter;
import chc.validate.Statistics;
import chc.validate.TemporalSplit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import org.eclipse.jgit.api.errors.GitAPIException;

/**
 * The exit test: calibrates the ranking on {@code t0..t1} vs {@code t1..t2} using the same {@code
 * ScorecardBuilder#buildHoldout} machinery {@code chc audit} does (it omits {@code
 * .withPatterns(...)}, harmless here since patterns feed only {@code sgcEdgeGradePat}, which is
 * neither a calibrated candidate nor a card candidate). It (a) bounds the calibration label below
 * {@code t2} so it cannot see the evaluation window, and (b) measures every ranked metric
 * &mdash; the calibrated candidates and every baseline &mdash; on a snapshot of the repo
 * <em>at</em> {@code t2}, not at {@code HEAD}, so structure computed after the evaluation window
 * cannot leak into what gets ranked. Precision@20 is then scored against whether each top-20 pair
 * actually co-changed in {@code t2..end}.
 *
 * <p>The calibrated candidates ({@code cocc}, {@code clientMethodCount}, {@code usedApiSurfaceSize},
 * gated by the calibration card) are compared against four baselines: {@code cbo} (raw, "as
 * tools ship it" &mdash; higher ranked as riskier), {@code sloc} (higher ranked as riskier),
 * past co-change support in {@code t0..t2} (more past co-changes ranked as riskier), and
 * {@code cocc} alone, ungated by the calibration card.
 *
 * <p>The eval-window ground truth and the past-support baseline are keyed on the {@code t2}
 * pairs and counted straight from the survivors. An earlier version keyed them on {@code HEAD}'s
 * graph, so a {@code t2} pair deleted before {@code HEAD} was always a miss; that bias is gone.
 * The calibration label inside {@code buildHoldout} still uses {@code HEAD}'s gating.
 *
 * <p><strong>One known source of bias:</strong> the bounded eval/calibration-test windows right-censor {@link chc.propagation.CoChangeJoiner}'s
 * forward-looking headline window (14 days): a gated commit within 14 days of a window's own
 * upper bound can only partially observe its own co-change opportunity, which biases counts
 * toward 0 near every boundary.
 */
public final class ExitTestHarness {

  /** One ranking's precision@20 result. {@code selected} is usually {@link #K}, but can be
   * fewer (a repo with under {@link #K} eligible pairs) or 0 ({@link RankStatus#REFUSED}). */
  public record BaselineResult(String name, int selected, int hits, Double precisionAt20) {}

  public record ExitTestReport(
      Path repo,
      double cut1,
      double cut2,
      TemporalSplit.Summary calibration,
      int evalTransactions,
      String t2Sha,
      CalibrationCard calibrationCard,
      BaselineResult cbo,
      BaselineResult sloc,
      BaselineResult pastCoChangeSupport,
      BaselineResult coccAlone,
      BaselineResult p0Pooled,
      BaselineResult p0WithinClient,
      /** {@code clientsUnderK} of {@code totalClients} clients (at {@code t2}) have fewer than
       * {@link #K} pairs of their own. When most clients are under that, {@code p0WithinClient}
       * approaches "select nearly everything". */
      int totalClients,
      int clientsUnderK,
      ColdStart coldStart,
      List<PairRow> pairs) {}

  /** One {@code t2} pair with every value the rankings saw and its eval-window outcome, for {@code --dump}. */
  public record PairRow(
      PairMetrics metrics, Double p0Score, int pastSupport, int evalCoChanges, double serverCbo,
      int serverSloc) {}

  /**
   * The same rankings restricted to pairs with no past co-change support in {@code t0..t2}
   * &mdash; the population where "has it co-changed before"
   * cannot rank. {@code baseRate} is the share of those pairs that co-change in the eval window,
   * i.e. the precision a random ranking would get.
   */
  public record ColdStart(int pairs, int positives, Double baseRate, List<ColdResult> rankings) {}

  /** One ranking on the cold-start population: precision@20 and AUC over every cold pair. */
  public record ColdResult(BaselineResult atK, Double auc) {}

  private static final int K = 20;

  public ExitTestReport run(Path root, double cut1, double cut2)
      throws IOException, GitAPIException {
    List<Transaction> transactions = new HistoryExtractor().extract(root);
    TemporalSplit.ThreeWay split = TemporalSplit.threeWay(transactions, cut1, cut2);
    // History-derived gating is inherently point-in-time correct —
    // reused as-is from HEAD, same as chc.cli.AuditCommand's own holdout call.
    AnalysisReport report = new RepoScorer().analyze(root);

    Path t2Root = Files.createTempDirectory("chc-exittest-t2-");
    try {
      GitTreeSnapshot.writeJavaFiles(root, split.t2Sha(), t2Root);

      List<PairMetrics> allPairsT2 = new StructuralGraphBuilder().build(t2Root);
      List<PairMetrics> pairsT2 = allPairsT2.stream().filter(PairMetrics::uses).toList();
      List<ClassMetrics> classMetricsT2 = new ClassMetricsCalculator().build(t2Root, allPairsT2);
      Map<String, ClassMetrics> classByFqnT2 = new LinkedHashMap<>();
      for (ClassMetrics cm : classMetricsT2) {
        classByFqnT2.put(cm.classFqn(), cm);
      }
      Map<String, Integer> slocT2 = new SlocCounter().count(t2Root);

      VolatilityTable trainVolatility =
          VolatilityTable.estimateFitted(root, split.calibrationSplit().train());
      var scorecardHoldout =
          new ScorecardBuilder()
              .buildHoldout(
                  t2Root, allPairsT2, report, classMetricsT2, split.calibrationSplit(),
                  trainVolatility, split.t2());
      CalibrationCard card =
          CalibrationCard.from(scorecardHoldout, split.calibrationSplit().summary());
      Ranking ranking = new CalibratedRanker().rank(pairsT2, card);

      // Both counts are keyed on the t2 graph. They used to come from HEAD's gated commits,
      // so a t2 pair deleted before HEAD could never score a hit.
      List<Transaction> survivors = report.historySummary().survivors();
      List<PairKey> keysT2 = pairsT2.stream().map(PairMetrics::key).toList();
      Map<PairKey, Integer> evalCounts =
          CoChangeWindow.coChangeCounts(keysT2, survivors, split.t2(), null);
      Set<PairKey> coChangedInEval =
          keysWithPositiveCount(evalCounts);
      Map<PairKey, Integer> pastSupport =
          CoChangeWindow.coChangeCounts(keysT2, survivors, null, split.t2());

      ToDoubleFunction<PairMetrics> cboValue = p -> {
        ClassMetrics cm = classByFqnT2.get(p.key().server());
        return cm == null ? Double.NEGATIVE_INFINITY : cm.cbo();
      };
      ToDoubleFunction<PairMetrics> slocValue = p -> {
        Integer s = slocT2.get(p.key().server());
        return s == null ? Double.NEGATIVE_INFINITY : s;
      };
      BaselineResult cbo = precisionAt20("cbo", pairsT2, cboValue, coChangedInEval);
      BaselineResult sloc = precisionAt20("sloc", pairsT2, slocValue, coChangedInEval);
      BaselineResult pastCoChangeSupport =
          precisionAt20(
              "past co-change support", pairsT2,
              p -> (double) pastSupport.getOrDefault(p.key(), 0), coChangedInEval);
      BaselineResult coccAlone =
          precisionAt20("cocc alone", pairsT2, PairMetrics::cocc, coChangedInEval);
      BaselineResult p0Pooled = p0PooledPrecision(ranking, coChangedInEval);
      BaselineResult p0WithinClient = p0WithinClientPrecision(ranking, coChangedInEval);

      Map<String, Integer> pairsByClient = new LinkedHashMap<>();
      for (PairMetrics p : pairsT2) {
        pairsByClient.merge(p.key().client(), 1, Integer::sum);
      }
      long clientsUnderK = pairsByClient.values().stream().filter(c -> c < K).count();

      List<PairMetrics> coldPairs =
          pairsT2.stream().filter(p -> pastSupport.getOrDefault(p.key(), 0) == 0).toList();
      Map<PairKey, Double> p0Score = new HashMap<>();
      for (Ranking.Row row : ranking.rows()) {
        p0Score.put(new PairKey(row.client(), row.server()), row.score());
      }
      List<ColdResult> coldRankings = new ArrayList<>();
      coldRankings.add(
          ranking.status() == RankStatus.REFUSED
              ? new ColdResult(new BaselineResult("calibrated ranking (pooled)", 0, 0, null), null)
              : coldResult(
                  "calibrated ranking (pooled)", coldPairs, p -> p0Score.getOrDefault(p.key(), Double.NEGATIVE_INFINITY),
                  coChangedInEval));
      coldRankings.add(coldResult("cbo", coldPairs, cboValue, coChangedInEval));
      coldRankings.add(coldResult("sloc", coldPairs, slocValue, coChangedInEval));
      coldRankings.add(coldResult("cocc alone", coldPairs, PairMetrics::cocc, coChangedInEval));
      int coldPositives =
          (int) coldPairs.stream().filter(p -> coChangedInEval.contains(p.key())).count();
      ColdStart coldStart =
          new ColdStart(
              coldPairs.size(), coldPositives,
              coldPairs.isEmpty() ? null : (double) coldPositives / coldPairs.size(),
              coldRankings);

      return new ExitTestReport(
          root, cut1, cut2, split.calibrationSplit().summary(), split.eval().size(),
          split.t2Sha(), card, cbo, sloc, pastCoChangeSupport, coccAlone, p0Pooled,
          p0WithinClient, pairsByClient.size(), (int) clientsUnderK, coldStart,
          pairsT2.stream()
              .map(p -> new PairRow(
                  p, p0Score.get(p.key()), pastSupport.getOrDefault(p.key(), 0),
                  evalCounts.getOrDefault(p.key(), 0), cboValue.applyAsDouble(p),
                  slocT2.getOrDefault(p.key().server(), -1)))
              .toList());
    } finally {
      GitTreeSnapshot.cleanUp(t2Root, "exit-test");
    }
  }

  private static Set<PairKey> keysWithPositiveCount(Map<PairKey, Integer> counts) {
    Set<PairKey> result = new LinkedHashSet<>();
    for (Map.Entry<PairKey, Integer> e : counts.entrySet()) {
      if (e.getValue() > 0) {
        result.add(e.getKey());
      }
    }
    return result;
  }

  private static BaselineResult precisionAt20(
      String name, List<PairMetrics> pairs, ToDoubleFunction<PairMetrics> value,
      Set<PairKey> coChanged) {
    List<PairKey> ordered =
        pairs.stream()
            .sorted(
                Comparator.comparingDouble(value)
                    .reversed()
                    .thenComparing((PairMetrics p) -> p.key().client())
                    .thenComparing(p -> p.key().server()))
            .map(PairMetrics::key)
            .toList();
    return scoreTopK(name, ordered, coChanged);
  }

  private static ColdResult coldResult(
      String name, List<PairMetrics> pairs, ToDoubleFunction<PairMetrics> value,
      Set<PairKey> coChanged) {
    double[] scores = new double[pairs.size()];
    boolean[] labels = new boolean[pairs.size()];
    for (int i = 0; i < pairs.size(); i++) {
      scores[i] = value.applyAsDouble(pairs.get(i));
      labels[i] = coChanged.contains(pairs.get(i).key());
    }
    double auc = Statistics.auc(scores, labels);
    return new ColdResult(
        precisionAt20(name, pairs, value, coChanged), Double.isNaN(auc) ? null : auc);
  }

  /** Top-20 pairs system-wide by {@code pooledRank} (pooled precision@20). */
  private static BaselineResult p0PooledPrecision(Ranking ranking, Set<PairKey> coChanged) {
    if (ranking.status() == RankStatus.REFUSED) {
      return new BaselineResult("calibrated ranking (pooled)", 0, 0, null);
    }
    List<PairKey> ordered =
        ranking.rows().stream().map(r -> new PairKey(r.client(), r.server())).toList();
    return scoreTopK("calibrated ranking (pooled)", ordered, coChanged);
  }

  /**
   * Per client, the top {@code min(20, clientPairs)} of that client's own pairs (in the same
   * score-descending order the pooled ranking is already sorted in &mdash; {@code
   * ranking.rows()} is pooled-sorted, so each client's pairs appear as a score-descending
   * subsequence of it), unioned across clients ({@code ranking.json}'s own {@code
   * withinClientRank} does not itself resolve to a single top-N selection when ties sit at the
   * boundary, so this reuses the underlying total order instead of filtering on the rank field).
   */
  private static BaselineResult p0WithinClientPrecision(Ranking ranking, Set<PairKey> coChanged) {
    if (ranking.status() == RankStatus.REFUSED) {
      return new BaselineResult("calibrated ranking (within-client)", 0, 0, null);
    }
    Map<String, List<PairKey>> byClient = new LinkedHashMap<>();
    for (Ranking.Row row : ranking.rows()) {
      byClient.computeIfAbsent(row.client(), c -> new ArrayList<>())
          .add(new PairKey(row.client(), row.server()));
    }
    List<PairKey> selected = new ArrayList<>();
    for (List<PairKey> clientPairs : byClient.values()) {
      selected.addAll(clientPairs.subList(0, Math.min(K, clientPairs.size())));
    }
    // Each client already contributed at most K of its own pairs above. Re-truncating the
    // union to K here would silently keep only the first client's share (whichever client
    // happens to own the highest-scoring pair) and drop every other client's selection.
    return scoreSelection("calibrated ranking (within-client)", selected, coChanged);
  }

  /** Top-{@code K} of {@code ordered}, an already score-sorted full ranking. */
  private static BaselineResult scoreTopK(String name, List<PairKey> ordered, Set<PairKey> coChanged) {
    return scoreSelection(name, ordered.subList(0, Math.min(K, ordered.size())), coChanged);
  }

  /** Precision over {@code selected} as given, with no further truncation. Use it for a selection
   * that was already capped by its own caller (e.g. per-client, before the union). */
  private static BaselineResult scoreSelection(
      String name, List<PairKey> selected, Set<PairKey> coChanged) {
    long hits = selected.stream().filter(coChanged::contains).count();
    Double precision = selected.isEmpty() ? null : (double) hits / selected.size();
    return new BaselineResult(name, selected.size(), (int) hits, precision);
  }
}
