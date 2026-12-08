package chc.cli;

import chc.classmetrics.ClassMetrics;
import chc.classmetrics.ClassMetricsCalculator;
import chc.changes.TypeHierarchyIndex;
import chc.exittest.GitTreeSnapshot;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import chc.hotspot.HotspotDetector;
import chc.hotspot.HotspotDigest;
import chc.hotspot.HotspotFinding;
import chc.idc.IdcCalculator;
import chc.idc.IdcScore;
import chc.idc.Kappa;
import chc.idc.VolatilityTable;
import chc.patterns.PatternEffect;
import chc.patterns.PatternEffectAnalyzer;
import chc.patterns.PatternInstance;
import chc.patterns.PatternDetector;
import chc.rank.CalibratedRanker;
import chc.rank.CalibrationCard;
import chc.rank.Ranking;
import chc.report.AuditHtmlWriter;
import chc.report.AuditJsonWriter;
import chc.report.AuditReport;
import chc.report.CoCCPair;
import chc.report.RankingJsonWriter;
import chc.report.ReportHtmlWriter;
import chc.sgc.SgcCalculator;
import chc.sgc.SgcProfile;
import chc.sgc.Stability;
import chc.report.ReportJsonWriter;
import chc.score.AnalysisReport;
import chc.score.RepoScorer;
import chc.structure.GraphJsonWriter;
import chc.structure.MethodEdgeWriter;
import chc.structure.PairMetrics;
import chc.structure.RelationshipKind;
import chc.structure.StructuralGraphBuilder;
import chc.validate.Scorecard;
import chc.validate.ScorecardBuilder;
import chc.validate.SlocCounter;
import chc.validate.TemporalSplit;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * The rest of the metric catalogue that {@code chc analyze} doesn't already emit: class metrics,
 * hotspot flags, pattern annotations, and the predictor validity scorecard — plus the
 * same pair-level {@code report.json}/{@code report.html} {@code analyze} produces, so one
 * command covers the whole taxonomy in one run.
 */
@Command(
    name = "audit",
    description =
        "Run every analysis (pair scores, class metrics, hotspots, pattern annotations, IDC, "
            + "SGC profiles, predictor scorecard) and write a combined report.")
public final class AuditCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a directory containing Java source and a git repo.")
  private Path root;

  @Spec private CommandSpec spec;

  @Option(names = {"-o", "--out"}, description = "Output directory for the report files.")
  private Path outDir = Path.of("chc-audit");

  @Option(
      names = "--holdout-cut",
      description =
          "Training fraction (by commit time) for the temporal holdout scorecard, in (0, 1).")
  private double holdoutCut = 0.7;

  @Option(
      names = "--structure-at-cut",
      description =
          "Measure the holdout scorecard's structure at the last training commit instead of HEAD "
              + "(for leak sizing).")
  private boolean structureAtCut;

  @Option(
      names = "--idc-alpha",
      description =
          "Fixed IDC shrinkage-prior alpha, overriding the default empirical beta-binomial fit. "
              + "Applied to both the in-sample and holdout volatility tables.")
  private Double idcAlpha;

  /** Stage timing to stderr when -Dchc.timing is set (profiling; no effect on outputs). */
  @FunctionalInterface
  private interface Stage<T> {
    T run() throws Exception;
  }

  private static <T> T timed(String stage, Stage<T> body) throws Exception {
    long t0 = System.nanoTime();
    T result = body.run();
    if (System.getProperty("chc.timing") != null) {
      System.err.printf("[chc-timing] %s %.1fs%n", stage, (System.nanoTime() - t0) / 1e9);
      if (stage.equals("repoScorer")) {
        System.err.printf(
            "[chc-timing] differ thread-time: snapshots %.1fs member %.1fs dispatch %.1fs"
                + " (%d diffs, %d dispatch)%n",
            chc.changes.AtomicChangeDiffer.SNAPSHOT_NS.sum() / 1e9,
            chc.changes.AtomicChangeDiffer.MEMBER_NS.sum() / 1e9,
            chc.changes.AtomicChangeDiffer.DISPATCH_NS.sum() / 1e9,
            chc.changes.AtomicChangeDiffer.DIFF_CALLS.sum(),
            chc.changes.AtomicChangeDiffer.DISPATCH_CALLS.sum());
      }
    }
    return result;
  }

  @Override
  public Integer call() {
    // Checked before any work, with the same rules the volatility table enforces.
    if (!(holdoutCut > 0.0 && holdoutCut < 1.0)) {
      throw new ParameterException(
          spec.commandLine(), "--holdout-cut must be in (0, 1), was " + holdoutCut);
    }
    if (idcAlpha != null && !(idcAlpha > 0.0)) {
      throw new ParameterException(
          spec.commandLine(), "--idc-alpha must be > 0, was " + idcAlpha);
    }
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }

    try {
      List<PairMetrics> allPairs = timed("graph", () -> new StructuralGraphBuilder().build(root));
      List<PairMetrics> pairs = allPairs.stream().filter(PairMetrics::uses).toList();

      // One history extraction, shared with RepoScorer (its blob index must be the one the
      // extraction used); the index is dropped right after analyze so it is not held for the
      // rest of the audit.
      TypeHierarchyIndex[] blobIndex = {new TypeHierarchyIndex()};
      List<Transaction> transactions =
          timed("history", () -> new HistoryExtractor(blobIndex[0]).extract(root));
      // The differ already parses every transaction it classifies; keep only each one's tally so
      // the volatility pass below does not re-parse those snapshots (tallies, not ASTs).
      ConcurrentHashMap<String, Map<String, int[]>> tallyCache = new ConcurrentHashMap<>();
      AnalysisReport analysisReport =
          timed(
              "repoScorer",
              () ->
                  new RepoScorer()
                      .analyze(
                          root,
                          allPairs,
                          transactions,
                          blobIndex[0],
                          (t, s) -> tallyCache.put(t.sha(), VolatilityTable.tallyOf(t, s))));
      blobIndex[0] = null;
      List<ClassMetrics> classMetrics =
          timed("classMetrics", () -> new ClassMetricsCalculator().build(root, allPairs));
      List<HotspotFinding> hotspots =
          new HotspotDetector()
              .detect(
                  pairs,
                  analysisReport.historySummary().survivors(),
                  HotspotDetector.DEFAULT_COCHANGE_THRESHOLD);
      List<PatternInstance> patterns = timed("patterns", () -> new PatternDetector().detect(root));
      TemporalSplit split = TemporalSplit.at(transactions, holdoutCut);
      VolatilityTable.Pair volatilityPair =
          timed(
              "volatility",
              () ->
                  VolatilityTable.estimateWithTrain(
                      root, transactions, split.train(), idcAlpha, tallyCache));
      VolatilityTable volatility = volatilityPair.full();
      VolatilityTable trainVolatility = volatilityPair.train();
      List<IdcScore> idcScores =
          new IdcCalculator(Kappa.DEFAULT).computeFromPairs(allPairs, volatility);
      Map<String, ClassMetrics> classByFqn = new HashMap<>();
      for (ClassMetrics cm : classMetrics) {
        classByFqn.put(cm.classFqn(), cm);
      }
      List<SgcProfile> sgcProfiles =
          new SgcCalculator(Stability.INTERFACE).computeFromPairs(allPairs, classByFqn);
      Scorecard scorecard =
          timed(
              "scorecard",
              () ->
                  new ScorecardBuilder()
                      .withPatterns(patterns)
                      .build(root, allPairs, analysisReport, classMetrics, transactions, volatility));

      Scorecard scorecardHoldout =
          timed(
              "scorecardHoldout",
              () -> {
                ScorecardBuilder builder = new ScorecardBuilder().withPatterns(patterns);
                if (structureAtCut) {
                  return buildHoldoutAtCut(builder, analysisReport, split, trainVolatility);
                }
                return builder.buildHoldout(
                    root, allPairs, analysisReport, classMetrics, split, trainVolatility);
              });

      // Pattern-effect analysis — observational, never a scoring input.
      Map<String, Integer> serverSloc = timed("sloc", () -> new SlocCounter().count(root));
      List<PatternEffect> patternEffects =
          new PatternEffectAnalyzer().analyze(
              analysisReport.pairScores(), patterns, serverSloc);

      // Coupling factor (CF): system-level, one per repo.
      Set<String> allClassNames = new HashSet<>();
      for (ClassMetrics cm : classMetrics) {
        allClassNames.add(cm.classFqn());
      }
      int n = allClassNames.size();
      long nonInheritanceClientPairs =
          pairs.stream()
              .filter(p -> p.uses() && p.relationshipKind() != RelationshipKind.ANCESTOR)
              .count();
      long pairSpace = (long) n * n - n;
      double couplingFactor =
          pairSpace == 0 ? 0.0 : (double) nonInheritanceClientPairs / pairSpace;

      // Collect CoCC pairs from all pairs with structural dependencies
      List<CoCCPair> coccPairs = pairs.stream()
          .filter(p -> p.uses() && p.cocc() > 0.0)
          .map(p -> new CoCCPair(p.key().client(), p.key().server(), p.cocc()))
          .toList();

      // The calibration card gates a fixed candidate list by its own holdout verdict; the ranker
      // scores the current snapshot with it.
      CalibrationCard calibrationCard = CalibrationCard.from(scorecardHoldout, split.summary());
      Ranking ranking = new CalibratedRanker().rank(pairs, calibrationCard);

      AuditReport auditReport =
          new AuditReport(
              classMetrics, hotspots, patterns, scorecard, patternEffects, couplingFactor,
              coccPairs, idcScores, volatility, scorecardHoldout, split.summary(),
              sgcProfiles, calibrationCard, ranking,
              HotspotDigest.build(
                  hotspots, classMetrics, analysisReport.historySummary().survivors()));

      Files.createDirectories(outDir);
      Path pairJson = outDir.resolve("report.json");
      Path pairHtml = outDir.resolve("report.html");
      Path auditJson = outDir.resolve("audit.json");
      Path auditHtml = outDir.resolve("audit.html");
      Path rankingJson = outDir.resolve("ranking.json");
      new ReportJsonWriter().write(analysisReport, pairJson);
      new ReportHtmlWriter().write(analysisReport, pairHtml);
      new AuditJsonWriter().write(auditReport, auditJson);
      new AuditHtmlWriter().write(auditReport, auditHtml);
      new RankingJsonWriter().write(ranking, rankingJson);
      Path graphJsonl = outDir.resolve("graph.jsonl");
      Path methodsJsonl = outDir.resolve("methods.jsonl");
      try (PrintStream out =
          new PrintStream(Files.newOutputStream(graphJsonl), false, StandardCharsets.UTF_8)) {
        new GraphJsonWriter().write(pairs, out);
        if (out.checkError()) {
          throw new IOException("failed writing " + graphJsonl.getFileName());
        }
      }
      new MethodEdgeWriter().write(pairs, methodsJsonl);

      System.out.println(pairJson);
      System.out.println(pairHtml);
      System.out.println(auditJson);
      System.out.println(auditHtml);
      System.out.println(rankingJson);
      return 0;
    } catch (Exception e) {
      System.err.println("Failed to audit " + root + ": " + e.getMessage());
      return 1;
    }
  }

  private Scorecard buildHoldoutAtCut(
      ScorecardBuilder builder, AnalysisReport analysisReport, TemporalSplit split,
      VolatilityTable trainVolatility) throws IOException {
    if (split.train().isEmpty()) {
      throw new IllegalArgumentException("--structure-at-cut requires a training commit");
    }
    String sha = split.train().getLast().sha();
    Path tmpDir = Files.createTempDirectory("chc-audit-cut-");
    try {
      GitTreeSnapshot.writeJavaFiles(root, sha, tmpDir);
      System.err.println("Holdout structure measured at " + sha);
      List<PairMetrics> allPairsCut = new StructuralGraphBuilder().build(tmpDir);
      List<ClassMetrics> classMetricsCut = new ClassMetricsCalculator().build(tmpDir, allPairsCut);
      return builder.buildHoldout(
          tmpDir, allPairsCut, analysisReport, classMetricsCut, split, trainVolatility);
    } finally {
      GitTreeSnapshot.cleanUp(tmpDir, "audit cut");
    }
  }
}
