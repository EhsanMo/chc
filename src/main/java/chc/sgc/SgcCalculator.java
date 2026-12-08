package chc.sgc;

import chc.classmetrics.ClassMetrics;
import chc.structure.DependencyKind;
import chc.structure.PairMetrics;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * SGC &mdash; <b>Stability-Graded Coupling</b>, Moradi (2014)'s metric (ch. 3, table 3.3 after
 * Hitz&ndash;Montazeri), built beside IDC rather than into it. Where IDC keeps one of the table's three axes (relation type, as
 * {@code kappa}) and replaces the other two by a historical change rate {@code v_hat}, SGC keeps
 * all three and none of the history:
 *
 * <pre>
 *   grade(c &rarr; d) = 1                        if d is stable (a design commitment: an interface)
 *                  = row(tau)[iface]           if d unstable and c reaches only d's interface
 *                  = row(tau)[impl]            if d unstable and c reaches d's implementation
 *
 *   row: parameter / return / throws / annotation / generic bound  &rarr; {2, 4}
 *        superclass / interface-impl / local variable / field / static import / untyped &rarr; {3, 5}
 *   worst kind wins for {@link #edgeGrade} only &mdash; the profile below counts every kind.
 *
 *   SGC(c) = profile { n_1, n_2, n_3, n_4, n_5 }   &mdash; ordinal, never summed
 * </pre>
 *
 * The profile counts <b>relations</b>, not edges: an edge with two distinct relation kinds
 * contributes two grades (Moradi (2014) pp. 72&ndash;73), each from its own row. {@link #edgeGrade}
 * separately collapses an edge to one worst-kind number, for callers (scorecard) that need
 * exactly one grade per edge.
 *
 * <p>Only outgoing relations count. Every entity on either end of an edge is in the output; one
 * with no outgoing edge has an empty profile.
 */
public final class SgcCalculator {

  private static final int[] AGGREGATION_ROW = {1, 2, 4};
  private static final int[] SHARED_ROW = {1, 3, 5};

  private final Stability stability;

  public SgcCalculator(Stability stability) {
    this.stability = stability;
  }

  public Stability stability() {
    return stability;
  }

  /** Moradi (2014) table 3.3 row for one relation kind. */
  static int[] rowOf(DependencyKind kind) {
    return switch (kind) {
      case PARAM_TYPE, RETURN_TYPE, THROWS, ANNOTATION, GENERIC_BOUND -> AGGREGATION_ROW;
      case INHERITANCE, INTERFACE_IMPL, LOCAL_VAR, FIELD_TYPE, STATIC_IMPORT -> SHARED_ROW;
    };
  }

  /** The edge's grade in {@code 1..5}: the worst of its {@link #relationGrades(SgcEdge)}. */
  public int edgeGrade(SgcEdge edge) {
    int grade = 0;
    for (int g : relationGrades(edge)) {
      grade = Math.max(grade, g);
    }
    return grade;
  }

  /**
   * One grade per relation on the edge (Moradi (2014) pp. 72&ndash;73). Relation kinds are counted,
   * not merged into a single per-edge grade: an edge with both a parameter-type and a field-type
   * relation to the same server yields {@code {2, 3}}, not one worst-kind number.
   * {@link SgcEdge#kinds()} is a set of distinct kinds ({@link PairMetrics#dependencyKinds()}), so
   * this counts distinct kinds, not occurrences; two relations of the same kind count once (a known
   * gap). A kindless edge (pure member access) is itself one relation.
   */
  List<Integer> relationGrades(SgcEdge edge) {
    int column = stability.isStable(edge.serverAbstractness()) ? 0 : edge.implAccess() ? 2 : 1;
    if (edge.kinds().isEmpty()) {
      return List.of(SHARED_ROW[column]); // pure member access: "CC accesses a global variable of SC"
    }
    List<Integer> grades = new ArrayList<>(edge.kinds().size());
    for (DependencyKind kind : edge.kinds()) {
      grades.add(rowOf(kind)[column]);
    }
    return grades;
  }

  /** Moradi (2014) p. 32's qualitative band, {@code A} (best) &hellip; {@code E} (worst), for display only. */
  public static String letterGrade(int grade) {
    return switch (grade) {
      case 1 -> "A";
      case 2 -> "B";
      case 3 -> "C";
      case 4 -> "D";
      case 5 -> "E";
      default -> throw new IllegalArgumentException("expected a grade in 1..5, got " + grade);
    };
  }

  /** {@code grade &middot; log1p(usedSurfaceSize)} &mdash; the grade scaled by how much of the server the edge reaches. */
  public double edgeUsage(SgcEdge edge) {
    return edgeGrade(edge) * Math.log1p(edge.usedSurfaceSize());
  }

  /** Profiles every entity in the edges' universe, sorted by FQN. */
  public List<SgcProfile> compute(Collection<SgcEdge> edges) {
    TreeMap<String, int[]> counts = new TreeMap<>();
    for (SgcEdge edge : edges) {
      counts.computeIfAbsent(edge.server(), k -> new int[SgcProfile.GRADES]);
      int[] clientCounts = counts.computeIfAbsent(edge.client(), k -> new int[SgcProfile.GRADES]);
      for (int grade : relationGrades(edge)) {
        clientCounts[grade - 1]++;
      }
    }
    List<SgcProfile> profiles = new ArrayList<>(counts.size());
    counts.forEach(
        (fqn, n) -> {
          int out = 0;
          for (int c : n) {
            out += c;
          }
          profiles.add(new SgcProfile(fqn, out, n));
        });
    return profiles;
  }

  /** Convenience over the structural graph: keeps {@link PairMetrics#uses()} pairs only. */
  public List<SgcProfile> computeFromPairs(
      List<PairMetrics> pairs, Map<String, ClassMetrics> classByFqn) {
    List<SgcEdge> edges = new ArrayList<>();
    for (PairMetrics pair : pairs) {
      if (pair.uses()) {
        edges.add(SgcEdge.of(pair, classByFqn.get(pair.key().server())));
      }
    }
    return compute(edges);
  }
}
