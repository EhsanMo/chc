package chc.sgc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import chc.classmetrics.Abstractness;
import chc.structure.DependencyKind;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class SgcCalculatorTest {

  private static Set<DependencyKind> kinds(DependencyKind... kinds) {
    return kinds.length == 0 ? Set.of() : EnumSet.of(kinds[0], kinds);
  }

  private static SgcEdge edge(
      String c, String s, Abstractness server, boolean implAccess, DependencyKind... kinds) {
    return new SgcEdge(c, s, kinds(kinds), implAccess, server, 0);
  }

  private static final SgcCalculator SGC = new SgcCalculator(Stability.INTERFACE);

  @Test
  void stableServerGradesOneRegardlessOfRelationOrAccess() {
    for (DependencyKind kind : DependencyKind.values()) {
      assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.INTERFACE, true, kind))).isEqualTo(1);
      assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.INTERFACE, false, kind))).isEqualTo(1);
    }
    assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.INTERFACE, true))).isEqualTo(1);
  }

  @Test
  void unstableServerGradesByRelationRowAndAccessColumn() {
    // Moradi (2014) tab 3.3: parameter/aggregation row = {1, 2, 4}; local/super/shared/global row = {1, 3, 5}
    for (DependencyKind kind :
        List.of(
            DependencyKind.PARAM_TYPE, DependencyKind.RETURN_TYPE, DependencyKind.THROWS,
            DependencyKind.ANNOTATION, DependencyKind.GENERIC_BOUND)) {
      assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.CONCRETE, false, kind))).isEqualTo(2);
      assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.CONCRETE, true, kind))).isEqualTo(4);
    }
    for (DependencyKind kind :
        List.of(
            DependencyKind.INHERITANCE, DependencyKind.INTERFACE_IMPL, DependencyKind.LOCAL_VAR,
            DependencyKind.FIELD_TYPE, DependencyKind.STATIC_IMPORT)) {
      assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.CONCRETE, false, kind))).isEqualTo(3);
      assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.CONCRETE, true, kind))).isEqualTo(5);
    }
    // no recorded kind = pure member access = "accesses a global of SC"
    assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.CONCRETE, false))).isEqualTo(3);
    assertThat(SGC.edgeGrade(edge("c", "s", Abstractness.CONCRETE, true))).isEqualTo(5);
  }

  @Test
  void worstKindWinsOnAMultiKindEdge() {
    SgcEdge e =
        edge("c", "s", Abstractness.CONCRETE, false, DependencyKind.PARAM_TYPE, DependencyKind.FIELD_TYPE);
    assertThat(SGC.edgeGrade(e)).isEqualTo(3);
  }

  @Test
  void stabilityIsADesignCommitmentNotAHistoricalRate() {
    SgcEdge toAbstract = edge("c", "s", Abstractness.ABSTRACT, false, DependencyKind.PARAM_TYPE);
    SgcEdge toUnknown = new SgcEdge("c", "s", kinds(DependencyKind.PARAM_TYPE), false, null, 0);
    assertThat(SGC.edgeGrade(toAbstract)).isEqualTo(2);
    assertThat(new SgcCalculator(Stability.INTERFACE_OR_ABSTRACT).edgeGrade(toAbstract)).isEqualTo(1);
    // a server with no class metrics is not known to be stable: unstable
    assertThat(SGC.edgeGrade(toUnknown)).isEqualTo(2);
  }

  @Test
  void edgeUsageScalesTheGradeByUsedSurface() {
    SgcEdge e = new SgcEdge("c", "s", kinds(DependencyKind.LOCAL_VAR), true, Abstractness.CONCRETE, 9);
    assertThat(SGC.edgeUsage(e)).isCloseTo(5 * Math.log1p(9), within(1e-12));
  }

  @Test
  void profileIsOrdinalCountsPerGradeOverOutgoingEdgesOnly() {
    // Moradi (2014) bridge example: D = {1, 2, 2}
    List<SgcEdge> edges =
        List.of(
            edge("c", "IO", Abstractness.INTERFACE, false, DependencyKind.LOCAL_VAR),
            edge("c", "PDFFile", Abstractness.CONCRETE, false, DependencyKind.PARAM_TYPE),
            edge("c", "TextFile", Abstractness.CONCRETE, false, DependencyKind.PARAM_TYPE),
            edge("PDFFile", "c", Abstractness.CONCRETE, true, DependencyKind.LOCAL_VAR));

    Map<String, SgcProfile> byFqn = index(SGC.compute(edges));

    SgcProfile c = byFqn.get("c");
    assertThat(c.outDegree()).isEqualTo(3);
    assertThat(c.counts()).containsExactly(1, 2, 0, 0, 0);
    assertThat(c.meanGrade()).isCloseTo(5.0 / 3.0, within(1e-12));
    assertThat(c.unstableShare()).isCloseTo(2.0 / 3.0, within(1e-12));
    assertThat(c.severeShare()).isZero();
    assertThat(c.maxGrade()).isEqualTo(2);
    // PDFFile -> c is c's INCOMING edge: it feeds PDFFile's profile, not c's
    assertThat(byFqn.get("PDFFile").counts()).containsExactly(0, 0, 0, 0, 1);
    // an entity with no outgoing edge is in the universe with an empty profile
    SgcProfile io = byFqn.get("IO");
    assertThat(io.outDegree()).isZero();
    assertThat(io.meanGrade()).isNaN();
    assertThat(io.unstableShare()).isNaN();
    assertThat(io.maxGrade()).isZero();
    assertThat(byFqn.keySet()).containsExactly("IO", "PDFFile", "TextFile", "c");
  }

  @Test
  void patternedBridgeDominatesTheUnpatternedOne() {
    // Moradi (2014): with the Bridge pattern every server is stable, D = {1, 1, 1} < {1, 2, 2}
    List<SgcEdge> patterned =
        List.of(
            edge("c", "IO", Abstractness.INTERFACE, false, DependencyKind.LOCAL_VAR),
            edge("c", "PDFFile", Abstractness.INTERFACE, false, DependencyKind.PARAM_TYPE),
            edge("c", "TextFile", Abstractness.INTERFACE, false, DependencyKind.PARAM_TYPE));
    SgcProfile p = index(SGC.compute(patterned)).get("c");
    assertThat(p.counts()).containsExactly(3, 0, 0, 0, 0);
    assertThat(p.meanGrade()).isEqualTo(1.0);
    assertThat(p.unstableShare()).isZero();
    assertThat(p.dominates(new SgcProfile("x", 3, new int[] {1, 2, 0, 0, 0}))).isFalse();
    assertThat(new SgcProfile("x", 3, new int[] {1, 2, 0, 0, 0}).dominates(p)).isTrue();
  }

  @Test
  void profileCountsEachRelationSeparatelyNotTheEdgesWorstGrade() {
    // Moradi (2014) pp. 72-73: relation kinds on the same edge are counted separately, not merged into
    // one worst-kind grade per edge (that merging is what edgeGrade is for, kept for scorecard).
    SgcEdge e =
        edge("c", "s", Abstractness.CONCRETE, false, DependencyKind.PARAM_TYPE, DependencyKind.FIELD_TYPE);
    SgcProfile c = index(SGC.compute(List.of(e))).get("c");
    assertThat(c.outDegree()).isEqualTo(2); // two relations, not one edge
    assertThat(c.counts()).containsExactly(0, 1, 1, 0, 0); // PARAM_TYPE row -> 2, FIELD_TYPE row -> 3
    assertThat(SGC.edgeGrade(e)).isEqualTo(3); // edgeGrade still the worst-kind single number
  }

  @Test
  void profileCountsRepeatedGradesRatherThanDedupingThem() {
    // two of the three kinds land on the SAME grade (2): a Set<Integer>-of-grades bug would
    // collapse them and still pass the two-distinct-grade test above, so pin the repeat here.
    SgcEdge e =
        edge(
            "c", "s", Abstractness.CONCRETE, false,
            DependencyKind.PARAM_TYPE, DependencyKind.RETURN_TYPE, DependencyKind.FIELD_TYPE);
    SgcProfile c = index(SGC.compute(List.of(e))).get("c");
    assertThat(c.outDegree()).isEqualTo(3);
    assertThat(c.counts()).containsExactly(0, 2, 1, 0, 0); // PARAM_TYPE+RETURN_TYPE -> 2 (x2), FIELD_TYPE -> 3
  }

  @Test
  void profileCountsOneRelationForAKindlessMemberAccessEdge() {
    SgcEdge e = edge("c", "s", Abstractness.CONCRETE, true);
    SgcProfile c = index(SGC.compute(List.of(e))).get("c");
    assertThat(c.outDegree()).isEqualTo(1);
    assertThat(c.counts()).containsExactly(0, 0, 0, 0, 1);
  }

  @Test
  void letterGradeMapsTheFiveNumericGradesToTheQualitativeBands() {
    // Moradi (2014) p. 32 table: A/B/C/D/E = Excellent/Good/Average/Bad/Worst, best to worst
    assertThat(SgcCalculator.letterGrade(1)).isEqualTo("A");
    assertThat(SgcCalculator.letterGrade(2)).isEqualTo("B");
    assertThat(SgcCalculator.letterGrade(3)).isEqualTo("C");
    assertThat(SgcCalculator.letterGrade(4)).isEqualTo("D");
    assertThat(SgcCalculator.letterGrade(5)).isEqualTo("E");
    assertThatThrownBy(() -> SgcCalculator.letterGrade(0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SgcCalculator.letterGrade(6)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void dominanceIsCumulativeTopDownAndIncomparableProfilesTie() {
    SgcProfile a = new SgcProfile("a", 2, new int[] {0, 0, 0, 1, 1});
    SgcProfile b = new SgcProfile("b", 2, new int[] {0, 1, 0, 0, 1});
    SgcProfile x = new SgcProfile("x", 2, new int[] {0, 0, 2, 0, 0}); // {3,3} vs b {2,5}: incomparable
    assertThat(a.dominates(b)).isTrue();
    assertThat(b.dominates(a)).isFalse();
    assertThat(x.dominates(b)).isFalse();
    assertThat(b.dominates(x)).isFalse();
    assertThat(a.dominates(a)).isFalse();
  }

  @Test
  void profileRejectsMissingOrMisSizedCounts() {
    assertThatThrownBy(() -> new SgcProfile("a", 0, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("counts");
    assertThatThrownBy(() -> new SgcProfile("a", 0, new int[] {0, 0}))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static Map<String, SgcProfile> index(List<SgcProfile> profiles) {
    return profiles.stream()
        .collect(Collectors.toMap(SgcProfile::clientFqn, Function.identity(), (l, r) -> l,
            java.util.LinkedHashMap::new));
  }
}
