package chc.score;

import chc.history.FilterStackResult;
import chc.propagation.CommitClassification;
import chc.structure.PairKey;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The full output of {@link RepoScorer#analyze}: one repo's filter-stack summary plus every
 * structurally-{@code uses()} pair's {@link PairScore}, sorted by (client, server).
 *
 * <p>{@code gatedCommitsByPair} is the per-pair list of edge-gated server commits, each
 * pair's {@code matrices} were joined over, in chronological order &mdash; retained so the
 * temporal holdout ({@code chc.validate.ScorecardBuilder#buildHoldout}) can re-join the
 * same commits over a later time window without re-running classification. Empty for reports
 * built through the three-argument constructor.
 */
public record AnalysisReport(
    Path repoPath,
    FilterStackResult historySummary,
    List<PairScore> pairScores,
    Map<PairKey, List<CommitClassification>> gatedCommitsByPair) {

  public AnalysisReport {
    pairScores = List.copyOf(pairScores);
    gatedCommitsByPair = Collections.unmodifiableMap(new LinkedHashMap<>(gatedCommitsByPair));
  }

  /** Compatibility constructor for callers built before {@code gatedCommitsByPair} existed. */
  public AnalysisReport(Path repoPath, FilterStackResult historySummary, List<PairScore> pairScores) {
    this(repoPath, historySummary, pairScores, Map.of());
  }
}
