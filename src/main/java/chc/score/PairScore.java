package chc.score;

import chc.propagation.PropagationMatrix;
import chc.propagation.ReactionLagStats;
import chc.structure.PairKey;
import java.time.Duration;
import java.util.Map;

/**
 * One (client, server) pair's swept-window {@link PropagationMatrix} results, plus the structural
 * context {@link chc.structure.PairMetrics} already computes. {@code CDBC}'s final scalar and
 * {@code DS_S} are not included: they need interface stability {@code k} (estimated from history)
 * and {@code DLRE_s}, which are not computed here.
 *
 * <p>{@code edgeBirthSha} is the edge-birth commit: the earliest commit at which this pair's
 * structural edge already existed, or {@code null} if it predates the walked history. In that case
 * {@code matrices} falls back to the pair's entire filtered history. {@code freqClient} and
 * {@code freqServer} are each class's own commit-touch count, independent of the pair: the null
 * model against which co-change is judged coincidental or not.
 *
 * <p>{@code support}/{@code confClientToServer}/{@code confServerToClient} are ROSE's raw
 * same-commit co-occurrence count and its two asymmetric confidences, computed over the pair's full
 * filtered history, edge-agnostic like {@code freqClient}/{@code freqServer}. {@code reactionLag}
 * is the per-reaction lag distribution over the same edge-gated commits {@code matrices} uses, or
 * {@code null} when the pair never had a qualifying reaction.
 *
 * <p>{@code p0}/{@code expectedFp}/{@code lift}/{@code pValue} are the null-model fields:
 * {@code p0} is the baseline co-change probability (freq(c)/totalCommits),
 * {@code expectedFp} is the expected number of co-changes under independence, {@code lift} is
 * observed/expected, and {@code pValue} is the one-sided binomial tail probability. These are
 * computed from the headline window's {@code coChangeTruth}, the non-circular, visibility-
 * independent co-change target.
 *
 * <p>{@code primaryMatrix}/{@code secondaryMatrix} are the per-Δ 2×2 split
 * over PRIMARY and SECONDARY commits respectively. {@code passThroughRate} is the fraction of
 * inbound ripples {@code s} forwarded to {@code c} — the depth-2 blast-radius number. {@code
 * dampingFactor} = 1 − passThroughRate.
 */
public record PairScore(
    PairKey key,
    Map<Duration, PropagationMatrix> matrices,
    Duration headlineWindow,
    int clientMethodCount,
    double sumImplAlpha,
    double sumIfaceAlpha,
    int usedApiSurfaceSize,
    double implAccessRatio,
    String edgeBirthSha,
    int freqClient,
    int freqServer,
    int support,
    Double confClientToServer,
    Double confServerToClient,
    ReactionLagStats reactionLag,
    double p0,
    double expectedFp,
    double lift,
    double pValue,
    PropagationMatrix primaryMatrix,
    PropagationMatrix secondaryMatrix,
    Double passThroughRate,
    Double dampingFactor) {

  public PairScore {
    matrices = Map.copyOf(matrices);
  }

  /** The matrix at {@link #headlineWindow}, for a report's summary view. */
  public PropagationMatrix headline() {
    return matrices.get(headlineWindow);
  }
}
