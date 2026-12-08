package chc.sgc;

import java.util.Arrays;
import java.util.Objects;

/**
 * SGC for one client: the ordinal <em>profile</em> of its outgoing relations &mdash; how many sit
 * at each grade 1&hellip;5 of Moradi (2014) table 3.3. An edge with several distinct relation kinds
 * (e.g. both a parameter type and a field type to the same server) contributes one count per
 * kind, not one for the edge (Moradi (2014) pp. 72&ndash;73: relations are counted, not merged into a
 * worst-kind grade). Moradi (2014) is explicit that grades are ordinal and
 * must not be summed ({@code D = {1, 2, 2}}, not {@code 5}); this record therefore carries the
 * counts and offers only order-preserving summaries, never a sum.
 *
 * <ul>
 *   <li>{@link #meanGrade()} &mdash; average grade over the client's relations; size-free.
 *   <li>{@link #unstableShare()} &mdash; share of relations whose server is <em>not</em> a stable
 *       abstraction (grade &ge; 2): how much of the client's coupling is unshielded.
 *   <li>{@link #severeShare()} &mdash; share of relations at grade 4&ndash;5 (unstable server
 *       reached through its implementation).
 *   <li>{@link #maxGrade()} &mdash; the client's worst relation.
 *   <li>{@link #dominates(SgcProfile)} &mdash; Moradi (2014)'s ordinal comparison: {@code a} out-ranks
 *       {@code b} iff {@code a}'s top-down cumulative counts (relations at grade &ge; g, g =
 *       5&hellip;2) are &ge; {@code b}'s at every cutoff and &gt; at one. Incomparable profiles tie.
 * </ul>
 *
 * <p>A client with no outgoing relation has an empty profile: shares and mean are {@code NaN}
 * (undefined, not "perfectly stable"), {@code maxGrade} is 0.
 *
 * @param clientFqn the entity
 * @param outDegree number of outgoing relations (= sum of {@code counts}; &ge; number of edges,
 *     since a multi-kind edge contributes more than one relation)
 * @param counts relations at grade 1, 2, 3, 4, 5 &mdash; index {@code g - 1}
 */
public record SgcProfile(String clientFqn, int outDegree, int[] counts) {

  public static final int GRADES = 5;

  public SgcProfile {
    Objects.requireNonNull(counts, "counts");
    if (counts.length != GRADES) {
      throw new IllegalArgumentException("expected " + GRADES + " grade counts, got " + counts.length);
    }
    counts = counts.clone();
  }

  public int count(int grade) {
    return counts[grade - 1];
  }

  public double meanGrade() {
    if (outDegree == 0) {
      return Double.NaN;
    }
    double sum = 0.0;
    for (int g = 1; g <= GRADES; g++) {
      sum += (double) g * counts[g - 1];
    }
    return sum / outDegree;
  }

  public double unstableShare() {
    return share(2);
  }

  public double severeShare() {
    return share(4);
  }

  public int maxGrade() {
    for (int g = GRADES; g >= 1; g--) {
      if (counts[g - 1] > 0) {
        return g;
      }
    }
    return 0;
  }

  /** Share of relations at grade &ge; {@code from}; {@code NaN} with no relations. */
  private double share(int from) {
    if (outDegree == 0) {
      return Double.NaN;
    }
    return (double) atLeast(from) / outDegree;
  }

  private int atLeast(int grade) {
    int n = 0;
    for (int g = grade; g <= GRADES; g++) {
      n += counts[g - 1];
    }
    return n;
  }

  /** Ordinal dominance on counts: {@code this} is more coupled than {@code other}. */
  public boolean dominates(SgcProfile other) {
    boolean strict = false;
    for (int g = GRADES; g >= 2; g--) {
      int mine = atLeast(g);
      int theirs = other.atLeast(g);
      if (mine < theirs) {
        return false;
      }
      if (mine > theirs) {
        strict = true;
      }
    }
    return strict;
  }

  @Override
  public int[] counts() {
    return counts.clone();
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof SgcProfile p
        && clientFqn.equals(p.clientFqn)
        && outDegree == p.outDegree
        && Arrays.equals(counts, p.counts);
  }

  @Override
  public int hashCode() {
    return 31 * (31 * clientFqn.hashCode() + outDegree) + Arrays.hashCode(counts);
  }

  @Override
  public String toString() {
    return "SgcProfile[" + clientFqn + ", outDegree=" + outDegree + ", counts=" + Arrays.toString(counts) + "]";
  }
}
