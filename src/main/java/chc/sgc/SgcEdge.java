package chc.sgc;

import chc.classmetrics.Abstractness;
import chc.classmetrics.ClassMetrics;
import chc.structure.DependencyKind;
import chc.structure.PairMetrics;
import java.util.Set;

/**
 * One directed dependency {@code client &rarr; server} with the three inputs SGC's grade reads:
 * the dependency relation kinds (row of Moradi (2014) table 3.3), whether the client reaches the server's
 * implementation ({@code implAccessRatio > 0}, &mdash; the column split under "unstable"),
 * and the server's own abstractness (the stability column). {@code usedSurfaceSize} feeds the
 * usage-scaled edge variant only.
 *
 * @param serverAbstractness {@code null} when the server has no class metrics (graded unstable)
 */
public record SgcEdge(
    String client,
    String server,
    Set<DependencyKind> kinds,
    boolean implAccess,
    Abstractness serverAbstractness,
    int usedSurfaceSize) {

  /** The structural graph's view of an edge; callers should pass {@code uses()} pairs only. */
  public static SgcEdge of(PairMetrics pair, ClassMetrics server) {
    return new SgcEdge(
        pair.key().client(),
        pair.key().server(),
        pair.dependencyKinds(),
        pair.implAccessRatio() > 0.0,
        server == null ? null : server.abstractness(),
        pair.usedApiSurface().size());
  }
}
