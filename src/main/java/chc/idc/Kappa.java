package chc.idc;

import chc.structure.DependencyKind;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/**
 * IDC &mdash; coupling strength {@code kappa(tau) in [0, 1]}: the conditional probability that an
 * interface change to the server propagates along an edge of relation type {@code tau}. The
 * definition fixes only the ordering (inheritance/realization &gt; composition &gt; aggregation &gt;
 * association/call) and the bands ("near 1", "0.1&ndash;0.3"). The numbers below are this tool's
 * placement inside those bands, mapped onto the {@link DependencyKind}s. The dependency extraction
 * cannot tell composition from aggregation, so {@code FIELD_TYPE} sits between them.
 *
 * <p>An edge carrying several kinds takes the <em>strongest</em> one: if {@code c} both extends
 * {@code s} and takes it as a parameter, the inheritance channel dominates. An edge with no recorded
 * kind is a pure member reference (call / field access), i.e. association.
 *
 * <p>{@link #UNIT} is the unweighted form ({@code kappa == 1} everywhere). With it, the identity
 * {@code IDC(c) == outDegree(c)} holds whenever every {@code v(d) = 1}.
 */
public final class Kappa {

  static final double INHERITANCE = 1.0;
  static final double COMPOSITION = 0.6;
  static final double ASSOCIATION = 0.2;

  /** The weighting, as placed by this tool. */
  public static final Kappa DEFAULT = new Kappa(defaults(), ASSOCIATION);

  /** Every edge propagates with certainty; IDC degenerates to weighted out-degree. */
  public static final Kappa UNIT = new Kappa(constant(1.0), 1.0);

  private final Map<DependencyKind, Double> byKind;
  private final double untyped;

  private Kappa(Map<DependencyKind, Double> byKind, double untyped) {
    this.byKind = Collections.unmodifiableMap(new EnumMap<>(byKind));
    this.untyped = untyped;
  }

  private static Map<DependencyKind, Double> defaults() {
    Map<DependencyKind, Double> k = constant(ASSOCIATION);
    k.put(DependencyKind.INHERITANCE, INHERITANCE);
    k.put(DependencyKind.INTERFACE_IMPL, INHERITANCE);
    k.put(DependencyKind.FIELD_TYPE, COMPOSITION);
    return k;
  }

  private static Map<DependencyKind, Double> constant(double value) {
    Map<DependencyKind, Double> k = new EnumMap<>(DependencyKind.class);
    for (DependencyKind kind : DependencyKind.values()) {
      k.put(kind, value);
    }
    return k;
  }

  public double of(DependencyKind kind) {
    return byKind.get(kind);
  }

  /** Strongest kind on the edge; the association weight when the edge carries none. */
  public double of(Set<DependencyKind> kinds) {
    double max = Double.NEGATIVE_INFINITY;
    for (DependencyKind kind : kinds) {
      max = Math.max(max, of(kind));
    }
    return kinds.isEmpty() ? untyped : max;
  }
}
