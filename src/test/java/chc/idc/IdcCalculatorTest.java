package chc.idc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import chc.structure.DependencyKind;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IdcCalculatorTest {

  private static IdcCalculator.Edge edge(String c, String s, DependencyKind... kinds) {
    return edge(c, s, 0, kinds);
  }

  private static IdcCalculator.Edge edge(String c, String s, int usedSurfaceSize, DependencyKind... kinds) {
    Set<DependencyKind> set = kinds.length == 0 ? Set.of() : EnumSet.of(kinds[0], kinds);
    return new IdcCalculator.Edge(c, s, set, usedSurfaceSize);
  }

  @Test
  void idcSumsServerVolatilityOverOutgoingEdgesOnly() {
    VolatilityTable table =
        VolatilityTable.fromCounts(
            Map.of(
                "s1", new VolatilityTable.Counts(5, 10),
                "s2", new VolatilityTable.Counts(0, 10),
                "c", new VolatilityTable.Counts(10, 10)),
            10.0);
    List<IdcCalculator.Edge> edges = List.of(edge("c", "s1"), edge("c", "s2"), edge("s2", "c"));

    Map<String, IdcScore> byFqn = index(new IdcCalculator(Kappa.UNIT).compute(edges, table));

    assertThat(byFqn.get("c").idc())
        .isCloseTo(table.vHat("s1") + table.vHat("s2"), within(1e-12));
    assertThat(byFqn.get("c").outDegree()).isEqualTo(2);
    // s2 -> c is c's INCOMING edge; it must not feed c's score. s2's own score is v(c) only.
    assertThat(byFqn.get("s2").idc()).isCloseTo(table.vHat("c"), within(1e-12));
    assertThat(byFqn.get("s2").outDegree()).isEqualTo(1);
    // s1 has no outgoing edges: present in the universe with IDC 0.
    assertThat(byFqn.get("s1").idc()).isZero();
    assertThat(byFqn.get("s1").outDegree()).isZero();
  }

  @Test
  void degenerateCaseAllVolatilityOneReducesToOutDegree() {
    // Definition: v(d) = 1 for every d  ⇒  IDC(c) == out_degree(c).
    Map<String, VolatilityTable.Counts> certain =
        Map.of(
            "a", new VolatilityTable.Counts(7, 7),
            "b", new VolatilityTable.Counts(3, 3),
            "d", new VolatilityTable.Counts(1, 1));
    VolatilityTable table = VolatilityTable.fromCounts(certain, 10.0);
    List<IdcCalculator.Edge> edges =
        List.of(edge("a", "b"), edge("a", "d"), edge("b", "d"), edge("d", "a"), edge("a", "a"));

    for (IdcScore score : new IdcCalculator(Kappa.UNIT).compute(edges, table)) {
      assertThat(score.idc()).isCloseTo(score.outDegree(), within(1e-12));
      assertThat(score.idcUnweighted()).isCloseTo(score.outDegree(), within(1e-12));
    }
  }

  @Test
  void kappaWeightsEachEdgeByItsStrongestRelationKind() {
    VolatilityTable table =
        VolatilityTable.fromCounts(Map.of("s", new VolatilityTable.Counts(4, 8)), 10.0);
    double v = table.vHat("s");
    List<IdcCalculator.Edge> edges =
        List.of(
            edge("inh", "s", DependencyKind.INHERITANCE, DependencyKind.PARAM_TYPE),
            edge("fld", "s", DependencyKind.FIELD_TYPE),
            edge("call", "s"));

    Map<String, IdcScore> byFqn = index(new IdcCalculator(Kappa.DEFAULT).compute(edges, table));

    assertThat(byFqn.get("inh").idc()).isCloseTo(v * Kappa.DEFAULT.of(DependencyKind.INHERITANCE), within(1e-12));
    assertThat(byFqn.get("fld").idc()).isCloseTo(v * Kappa.DEFAULT.of(DependencyKind.FIELD_TYPE), within(1e-12));
    assertThat(byFqn.get("call").idc()).isCloseTo(v * Kappa.DEFAULT.of(Set.of()), within(1e-12));
    // Unweighted form ignores kappa entirely.
    assertThat(byFqn.get("inh").idcUnweighted()).isCloseTo(v, within(1e-12));
    assertThat(byFqn.get("call").idcUnweighted()).isCloseTo(v, within(1e-12));
  }

  @Test
  void edgeRiskIsVolatilityTimesKappa() {
    VolatilityTable table =
        VolatilityTable.fromCounts(Map.of("s", new VolatilityTable.Counts(1, 1)), 10.0);
    IdcCalculator calc = new IdcCalculator(Kappa.DEFAULT);
    assertThat(calc.edgeRisk(edge("c", "s", DependencyKind.INTERFACE_IMPL), table))
        .isCloseTo(table.vHat("s") * 1.0, within(1e-12));
    assertThat(calc.edgeRisk(edge("c", "s", DependencyKind.LOCAL_VAR), table))
        .isCloseTo(table.vHat("s") * Kappa.DEFAULT.of(DependencyKind.LOCAL_VAR), within(1e-12));
  }

  @Test
  void scoresAreSortedByClientFqn() {
    VolatilityTable table =
        VolatilityTable.fromCounts(Map.of("z", new VolatilityTable.Counts(1, 2)), 10.0);
    List<IdcScore> scores =
        new IdcCalculator(Kappa.UNIT).compute(List.of(edge("m", "z"), edge("a", "z")), table);
    assertThat(scores).extracting(IdcScore::clientFqn).containsExactly("a", "m", "z");
  }

  // ---- decoupling: shield / counterfactual / decoupling / absorbed ----

  private static VolatilityTable table(Map<String, Integer> interfaceChangingOutOf10) {
    Map<String, VolatilityTable.Counts> counts = new java.util.HashMap<>();
    interfaceChangingOutOf10.forEach((fqn, c) -> counts.put(fqn, new VolatilityTable.Counts(c, 10)));
    return VolatilityTable.fromCounts(counts, 10.0);
  }

  @Test
  void useEdgeToAnAbstractionIsShieldedByItsTransitiveSubtypes() {
    // ctx -> Iface (call); Abstract implements Iface; A, B extend Abstract.
    VolatilityTable t = table(Map.of("Iface", 0, "Abstract", 2, "A", 8, "B", 9, "ctx", 5));
    List<IdcCalculator.Edge> edges =
        List.of(
            edge("ctx", "Iface"),
            edge("Abstract", "Iface", DependencyKind.INTERFACE_IMPL),
            edge("A", "Abstract", DependencyKind.INHERITANCE),
            edge("B", "Abstract", DependencyKind.INHERITANCE));

    Map<String, IdcScore> byFqn = index(new IdcCalculator(Kappa.DEFAULT).compute(edges, t));

    double kappaCall = Kappa.DEFAULT.of(Set.of());
    double expectedShield = kappaCall * (t.vHat("Abstract") + t.vHat("A") + t.vHat("B"));
    IdcScore ctx = byFqn.get("ctx");
    assertThat(ctx.idc()).isCloseTo(kappaCall * t.vHat("Iface"), within(1e-12));
    assertThat(ctx.shield()).isCloseTo(expectedShield, within(1e-12));
    assertThat(ctx.counterfactual()).isCloseTo(ctx.idc() + expectedShield, within(1e-12));
    assertThat(ctx.decoupling())
        .isCloseTo(expectedShield / (ctx.idc() + expectedShield), within(1e-12))
        .isGreaterThanOrEqualTo(0.0)
        .isLessThan(1.0);
    // The interface is credited with exactly what it absorbed for ctx.
    assertThat(byFqn.get("Iface").absorbed()).isCloseTo(expectedShield, within(1e-12));
    assertThat(byFqn.get("Iface").shield()).isZero();
  }

  @Test
  void subtypeEdgesEarnNoShieldAndAClassNeverShieldsItself() {
    // A and B both implement Iface; neither is shielded from its sibling by Iface.
    VolatilityTable t = table(Map.of("Iface", 1, "A", 5, "B", 5));
    List<IdcCalculator.Edge> edges =
        List.of(
            edge("A", "Iface", DependencyKind.INTERFACE_IMPL),
            edge("B", "Iface", DependencyKind.INTERFACE_IMPL));

    Map<String, IdcScore> byFqn = index(new IdcCalculator(Kappa.DEFAULT).compute(edges, t));

    assertThat(byFqn.get("A").shield()).isZero();
    assertThat(byFqn.get("B").shield()).isZero();
    assertThat(byFqn.get("A").decoupling()).isZero();
    assertThat(byFqn.get("Iface").absorbed()).isZero();
  }

  @Test
  void variantsTheClientAlreadyDependsOnDirectlyAreNotShielded() {
    // A factory that news ConcreteA is not shielded from it; it IS shielded from ConcreteB.
    VolatilityTable t = table(Map.of("Product", 0, "ConcreteA", 6, "ConcreteB", 7, "factory", 3));
    List<IdcCalculator.Edge> edges =
        List.of(
            edge("factory", "Product", DependencyKind.RETURN_TYPE),
            edge("factory", "ConcreteA", DependencyKind.LOCAL_VAR),
            edge("ConcreteA", "Product", DependencyKind.INTERFACE_IMPL),
            edge("ConcreteB", "Product", DependencyKind.INTERFACE_IMPL));

    Map<String, IdcScore> byFqn = index(new IdcCalculator(Kappa.DEFAULT).compute(edges, t));

    double kappaCall = Kappa.DEFAULT.of(DependencyKind.RETURN_TYPE);
    assertThat(byFqn.get("factory").shield()).isCloseTo(kappaCall * t.vHat("ConcreteB"), within(1e-12));
  }

  @Test
  void noAbstractionsMeansZeroShieldAndZeroDecoupling() {
    VolatilityTable t = table(Map.of("s", 4));
    Map<String, IdcScore> byFqn =
        index(new IdcCalculator(Kappa.DEFAULT).compute(List.of(edge("c", "s")), t));
    assertThat(byFqn.get("c").shield()).isZero();
    assertThat(byFqn.get("c").decoupling()).isZero();
    assertThat(byFqn.get("c").counterfactual()).isCloseTo(byFqn.get("c").idc(), within(1e-12));
  }

  @Test
  void inheritanceCycleDoesNotHang() {
    VolatilityTable t = table(Map.of("X", 1, "Y", 1, "c", 1));
    List<IdcCalculator.Edge> edges =
        List.of(
            edge("X", "Y", DependencyKind.INHERITANCE),
            edge("Y", "X", DependencyKind.INHERITANCE),
            edge("c", "X"));
    Map<String, IdcScore> byFqn = index(new IdcCalculator(Kappa.UNIT).compute(edges, t));
    // Sub*(X) = {Y} (X itself excluded); c is shielded from Y.
    assertThat(byFqn.get("c").shield()).isCloseTo(t.vHat("Y"), within(1e-12));
  }

  @Test
  void decouplingIsNaNWhenThereIsNoHistory() {
    VolatilityTable t = VolatilityTable.fromCounts(Map.of(), 10.0);
    Map<String, IdcScore> byFqn =
        index(new IdcCalculator(Kappa.UNIT).compute(List.of(edge("c", "s")), t));
    assertThat(byFqn.get("c").decoupling()).isNaN();
    // shield/absorbed are NaN too — not a confident 0.0 next to a null idc.
    assertThat(byFqn.get("c").shield()).isNaN();
    assertThat(byFqn.get("s").absorbed()).isNaN();
    // idcUsage inherits the same honest-null via v_hat, no explicit branch needed.
    assertThat(byFqn.get("c").idcUsage()).isNaN();
  }

  // ---- idcUsage: idc weighted by log1p(usedSurfaceSize) ----

  @Test
  void idcUsageWeightsEachEdgeByLog1pOfUsedSurfaceSize() {
    VolatilityTable table =
        VolatilityTable.fromCounts(
            Map.of("heavy", new VolatilityTable.Counts(4, 8), "light", new VolatilityTable.Counts(4, 8)),
            10.0);
    List<IdcCalculator.Edge> edges =
        List.of(edge("c", "heavy", 9), edge("c", "light", 1));

    Map<String, IdcScore> byFqn = index(new IdcCalculator(Kappa.UNIT).compute(edges, table));

    double expected =
        table.vHat("heavy") * Math.log1p(9) + table.vHat("light") * Math.log1p(1);
    assertThat(byFqn.get("c").idcUsage()).isCloseTo(expected, within(1e-12));
    // idc itself (unweighted by usage) must not change with the usage weighting.
    assertThat(byFqn.get("c").idc()).isCloseTo(table.vHat("heavy") + table.vHat("light"), within(1e-12));
  }

  @Test
  void idcUsageIsZeroWhenUsedSurfaceSizeIsZero() {
    VolatilityTable table =
        VolatilityTable.fromCounts(Map.of("s", new VolatilityTable.Counts(1, 2)), 10.0);
    Map<String, IdcScore> byFqn =
        index(new IdcCalculator(Kappa.UNIT).compute(List.of(edge("c", "s", 0)), table));
    assertThat(byFqn.get("c").idcUsage()).isZero();
  }

  @Test
  void idcUsageAppliesKappaLikeIdc() {
    VolatilityTable table =
        VolatilityTable.fromCounts(Map.of("s", new VolatilityTable.Counts(4, 8)), 10.0);
    double v = table.vHat("s");
    Map<String, IdcScore> byFqn =
        index(
            new IdcCalculator(Kappa.DEFAULT)
                .compute(List.of(edge("c", "s", 3, DependencyKind.INHERITANCE)), table));
    assertThat(byFqn.get("c").idcUsage())
        .isCloseTo(v * Kappa.DEFAULT.of(DependencyKind.INHERITANCE) * Math.log1p(3), within(1e-12));
  }

  // ---- net: idc . (1 - decoupling) ----

  @Test
  void netEqualsIdcTimesOneMinusDecoupling() {
    VolatilityTable t = table(Map.of("Iface", 0, "Abstract", 2, "A", 8, "B", 9, "ctx", 5));
    List<IdcCalculator.Edge> edges =
        List.of(
            edge("ctx", "Iface"),
            edge("Abstract", "Iface", DependencyKind.INTERFACE_IMPL),
            edge("A", "Abstract", DependencyKind.INHERITANCE),
            edge("B", "Abstract", DependencyKind.INHERITANCE));

    IdcScore ctx = index(new IdcCalculator(Kappa.DEFAULT).compute(edges, t)).get("ctx");

    assertThat(ctx.net()).isCloseTo(ctx.idc() * (1.0 - ctx.decoupling()), within(1e-12));
    // documented equivalence: idc . (1 - shield/cf) == idc^2 / cf
    assertThat(ctx.net()).isCloseTo(ctx.idc() * ctx.idc() / ctx.counterfactual(), within(1e-12));
    assertThat(ctx.net()).isLessThan(ctx.idc());
  }

  @Test
  void netEqualsIdcWhenNothingIsShielded() {
    VolatilityTable t = table(Map.of("s", 4));
    IdcScore c = index(new IdcCalculator(Kappa.DEFAULT).compute(List.of(edge("c", "s")), t)).get("c");
    assertThat(c.decoupling()).isZero();
    assertThat(c.net()).isCloseTo(c.idc(), within(1e-12));
  }

  @Test
  void netIsNaNWhenThereIsNoHistory() {
    VolatilityTable t = VolatilityTable.fromCounts(Map.of(), 10.0);
    IdcScore c = index(new IdcCalculator(Kappa.UNIT).compute(List.of(edge("c", "s")), t)).get("c");
    assertThat(c.net()).isNaN();
  }

  private static Map<String, IdcScore> index(List<IdcScore> scores) {
    return scores.stream().collect(java.util.stream.Collectors.toMap(IdcScore::clientFqn, s -> s));
  }
}
