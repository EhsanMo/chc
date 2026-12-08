package chc.report;

import chc.classmetrics.ClassMetrics;
import chc.hotspot.HotspotDigestEntry;
import chc.hotspot.HotspotFinding;
import chc.idc.IdcScore;
import chc.idc.VolatilityTable;
import chc.sgc.SgcProfile;
import chc.patterns.PatternEffect;
import chc.patterns.PatternInstance;
import chc.rank.CalibrationCard;
import chc.rank.Ranking;
import chc.validate.Scorecard;
import chc.validate.TemporalSplit;
import java.util.List;

/**
 * Everything {@code chc analyze} does not already cover, joined for one combined report: class-level
 * metrics, hotspot flags, design-pattern annotations, the predictor scorecard, pattern-effect
 * analysis, CoCC pair-level conceptual coupling, and IDC (impact dependency coupling). Pair-level
 * scores stay in {@link chc.score.AnalysisReport}/{@code report.json}; this report carries the rest.
 *
 * @param couplingFactor MOOD coupling factor {@code CF}, a system-level scalar:
 *     {@code c is_client(c,s) / (n² − n)} over non-inheritance couplings. One number per
 *     repo, never scored. Reported as a repo descriptor for cross-repo comparison.
 * @param coccPairs CoCC pair-level conceptual coupling values for classes with structural
 *     dependencies
 * @param idcScores per-client IDC scores, one per entity with an outgoing edge
 * @param volatility server-volatility table the IDC scores and scorecard rows were computed from
 * @param scorecardHoldout temporal holdout: the same rows and verdict rules as {@code
 *     scorecard}, but with history-derived inputs (volatility, IDC, {@code k}) estimated
 *     from the training window only and co-change labels drawn from the test window only
 * @param holdout the split {@code scorecardHoldout} was built on
 * @param sgcProfiles per-client SGC profiles (Moradi (2014) table 3.3 &mdash; ordinal grade
 *     counts, never summed), one per entity with an outgoing edge; design-time only, no history
 * @param calibrationCard the calibration story for the ranking, built from {@code scorecardHoldout}
 * @param ranking the full pair ranking {@code calibrationCard} produces,
 *     written separately as {@code ranking.json}
 */
public record AuditReport(
    List<ClassMetrics> classMetrics,
    List<HotspotFinding> hotspots,
    List<PatternInstance> patterns,
    Scorecard scorecard,
    List<PatternEffect> patternEffects,
    double couplingFactor,
    List<CoCCPair> coccPairs,
    List<IdcScore> idcScores,
    VolatilityTable volatility,
    Scorecard scorecardHoldout,
    TemporalSplit.Summary holdout,
    List<SgcProfile> sgcProfiles,
    CalibrationCard calibrationCard,
    Ranking ranking,
    List<HotspotDigestEntry> hotspotDigest) {

  public AuditReport {
    classMetrics = List.copyOf(classMetrics);
    hotspots = List.copyOf(hotspots);
    patterns = List.copyOf(patterns);
    patternEffects = List.copyOf(patternEffects);
    coccPairs = List.copyOf(coccPairs);
    idcScores = List.copyOf(idcScores);
    sgcProfiles = List.copyOf(sgcProfiles);
    hotspotDigest = List.copyOf(hotspotDigest);
  }
}
