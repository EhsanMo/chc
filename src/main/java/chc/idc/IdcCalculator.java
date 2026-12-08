package chc.idc;

import chc.structure.DependencyKind;
import chc.structure.PairMetrics;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * IDC &mdash; per client {@code c}:
 *
 * <pre>
 *   IDC(c) = &Sigma; over edges (c &rarr; d) of  v_hat(d) &middot; kappa(tau(c &rarr; d))
 * </pre>
 *
 * Only <em>outgoing</em> edges count: a server's change propagates to its clients, never the
 * reverse. Every entity that appears on either end of an edge is in the output; one with no
 * outgoing edges scores {@code 0}.
 *
 * <p><b>Decoupling (this tool) &mdash;</b> The plain sum cannot tell a client that binds
 * to a stable abstraction apart from one that binds to the volatile concretions behind it; it
 * only ever grows with out-degree, so a Strategy context looks <em>more</em> coupled than a
 * class that hard-codes every strategy. To give the abstraction its credit, every non-subtype
 * edge {@code c &rarr; d} also earns a <em>shield</em>:
 *
 * <pre>
 *   shield(c &rarr; d) = kappa(c &rarr; d) &middot; &Sigma; v_hat(i)   for i in Sub*(d), i &ne; c, c &nrarr; i
 * </pre>
 *
 * where {@code Sub*(d)} is the transitive set of types that extend or implement {@code d}.
 * That is the exposure {@code c} would carry if it depended on the variants directly (the
 * pre-pattern shape: a switch over every case). Subtype edges earn nothing &mdash; a concrete
 * strategy was never going to depend on its siblings, so the interface saves it nothing there.
 * The same term is credited to {@code d} as <em>absorbed</em>, the server-side view.
 *
 * <p><b>Usage-weighted exposure.</b> {@code idc}/{@code idcEdgeRisk}
 * weight every edge to {@code d} identically regardless of how much of {@code d}'s surface
 * {@code c} actually reaches through it; {@code cdbc} and {@code usedApiSurfaceSize} beat plain
 * {@code idcEdgeRisk} on Netty (AUC 0.707 / 0.698 vs 0.531) precisely because they carry that
 * signal. {@code idcUsage(c) = &Sigma; v_hat(d)&middot;kappa(tau)&middot;g(usedSurfaceSize(c,d))},
 * {@code g = log1p} &mdash; a client that only calls one method on a volatile interface is not as
 * exposed as one that uses ten.
 */
public final class IdcCalculator {

  /**
   * One directed dependency {@code client &rarr; server} with its dependency relation kinds and the
   * count of server members {@code client} actually uses ({@link
   * PairMetrics#usedApiSurface()}{@code .size()}) &mdash; the ingredient {@link #idcUsage}
   * weights by (the IDC definition gives the edge a single scalar risk; it says nothing about how
   * much of the server's surface that edge actually touches).
   */
  public record Edge(String client, String server, Set<DependencyKind> kinds, int usedSurfaceSize) {

    /** The structural graph's view of an edge; callers should pass {@code uses()} pairs only. */
    public static Edge of(PairMetrics pair) {
      return new Edge(
          pair.key().client(), pair.key().server(), pair.dependencyKinds(),
          pair.usedApiSurface().size());
    }

    /** {@code client extends / implements server}: the client is one of the server's variants. */
    boolean isSubtype() {
      return kinds.contains(DependencyKind.INHERITANCE)
          || kinds.contains(DependencyKind.INTERFACE_IMPL);
    }
  }

  private final Kappa kappa;

  public IdcCalculator(Kappa kappa) {
    this.kappa = kappa;
  }

  /** {@code p(c &rarr; d) = v_hat(d) &middot; kappa(tau)} for one edge. */
  public double edgeRisk(Edge edge, VolatilityTable volatility) {
    return volatility.vHat(edge.server()) * kappa.of(edge.kinds());
  }

  /** Scores every entity in the edges' universe, sorted by FQN. */
  public List<IdcScore> compute(Collection<Edge> edges, VolatilityTable volatility) {
    // {outDegree, idc, idcUnweighted, shield, absorbed, idcUsage}
    TreeMap<String, double[]> acc = new TreeMap<>();
    Map<String, Map<String, Double>> out = new HashMap<>(); // client -> server -> kappa
    Map<String, Set<String>> subtypes = new HashMap<>(); // server -> direct subtypes
    for (Edge edge : edges) {
      acc.computeIfAbsent(edge.server(), k -> new double[6]);
      double[] client = acc.computeIfAbsent(edge.client(), k -> new double[6]);
      double v = volatility.vHat(edge.server());
      double k = kappa.of(edge.kinds());
      client[0] += 1;
      client[1] += v * k;
      client[2] += v;
      client[5] += v * k * Math.log1p(edge.usedSurfaceSize());
      out.computeIfAbsent(edge.client(), c -> new HashMap<>()).put(edge.server(), k);
      if (edge.isSubtype()) {
        subtypes.computeIfAbsent(edge.server(), s -> new HashSet<>()).add(edge.client());
      }
    }
    if (Double.isNaN(volatility.p0())) {
      // No history anywhere: nothing can be claimed shielded or absorbed (honest-null, same
      // rule as v_hat itself) — not "0.0", which would read as "certainly unshielded".
      acc.values().forEach(a -> a[3] = a[4] = Double.NaN);
    }

    Map<String, Set<String>> closure = new HashMap<>();
    for (Edge edge : edges) {
      String c = edge.client();
      String d = edge.server();
      if (c.equals(d) || edge.isSubtype()) {
        continue;
      }
      Set<String> variants = transitiveSubtypes(d, subtypes, closure);
      if (variants.isEmpty()) {
        continue;
      }
      Map<String, Double> direct = out.get(c);
      double sum = 0.0;
      for (String i : variants) {
        if (!i.equals(c) && !direct.containsKey(i)) {
          sum += volatility.vHat(i);
        }
      }
      double shield = direct.get(d) * sum;
      acc.get(c)[3] += shield;
      acc.get(d)[4] += shield;
    }

    List<IdcScore> scores = new ArrayList<>(acc.size());
    acc.forEach(
        (fqn, a) -> scores.add(new IdcScore(fqn, (int) a[0], a[1], a[2], a[3], a[4], a[5])));
    return scores;
  }

  /** Every type that transitively extends/implements {@code d}; cycle-safe, memoized. */
  private static Set<String> transitiveSubtypes(
      String d, Map<String, Set<String>> subtypes, Map<String, Set<String>> closure) {
    Set<String> known = closure.get(d);
    if (known != null) {
      return known;
    }
    Set<String> result = new HashSet<>();
    Deque<String> stack = new ArrayDeque<>();
    stack.push(d);
    while (!stack.isEmpty()) {
      for (String sub : subtypes.getOrDefault(stack.pop(), Set.of())) {
        if (!sub.equals(d) && result.add(sub)) {
          stack.push(sub);
        }
      }
    }
    closure.put(d, result);
    return result;
  }

  /** Convenience over the structural graph: keeps {@link PairMetrics#uses()} pairs only. */
  public List<IdcScore> computeFromPairs(List<PairMetrics> pairs, VolatilityTable volatility) {
    List<Edge> edges = new ArrayList<>();
    for (PairMetrics pair : pairs) {
      if (pair.uses()) {
        edges.add(Edge.of(pair));
      }
    }
    return compute(edges, volatility);
  }
}
