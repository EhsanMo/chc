package chc.patterns;

import static org.assertj.core.api.Assertions.assertThat;

import chc.propagation.PropagationMatrix;
import chc.propagation.ReactionLagStats;
import chc.score.PairScore;
import chc.structure.PairKey;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PatternEffectAnalyzerTest {

  private final PatternEffectAnalyzer analyzer = new PatternEffectAnalyzer();

  @Test
  void decoratorFacadeServersShowAbsorptionAdvantageOverSlocMatchedControl() {
    // Planted fixture: Decorator/Facade servers absorb more than SLOC-matched controls.
    // Population (servers holding DECORATOR or FACADE roles): high absorption ~0.8-0.9.
    // Control (SLOC-matched servers with no role): lower absorption ~0.4-0.5.
    int sloc = 200;

    // 12 population servers (DECORATOR role), each with 1 client pair.
    List<PairScore> popScores = new java.util.ArrayList<>();
    for (int i = 0; i < 12; i++) {
      String server = "pkg.Decorator" + i;
      popScores.add(
          makeScore("pkg.Client" + i, server, 0.8 + (i % 3) * 0.05, sloc));
    }
    // 12 control servers (no role), SLOC-matched, lower absorption.
    List<PairScore> ctrlScores = new java.util.ArrayList<>();
    for (int i = 0; i < 12; i++) {
      String server = "pkg.Plain" + i;
      ctrlScores.add(
          makeScore("pkg.ControlClient" + i, server, 0.4 + (i % 3) * 0.05, sloc));
    }
    List<PairScore> allScores = new java.util.ArrayList<>();
    allScores.addAll(popScores);
    allScores.addAll(ctrlScores);

    // SLOC map: all servers have the same SLOC (within ±20%).
    java.util.Map<String, Integer> serverSloc = new java.util.LinkedHashMap<>();
    for (PairScore s : allScores) {
      serverSloc.put(s.key().server(), sloc);
    }

    // Pattern: DECORATOR with COMPONENT role held by each Decorator server.
    java.util.Map<PatternRole, java.util.Set<String>> roles = new java.util.EnumMap<>(PatternRole.class);
    roles.put(PatternRole.DECORATOR, new java.util.LinkedHashSet<>());
    for (int i = 0; i < 12; i++) {
      roles.get(PatternRole.DECORATOR).add("pkg.Decorator" + i);
    }
    List<PatternInstance> patterns =
        List.of(new PatternInstance(PatternType.DECORATOR, roles));

    List<PatternEffect> effects = analyzer.analyze(allScores, patterns, serverSloc);

    assertThat(effects).hasSize(1);
    PatternEffect effect = effects.get(0);
    assertThat(effect.pattern()).isEqualTo(PatternType.DECORATOR);
    assertThat(effect.role()).isEqualTo(PatternRole.DECORATOR);
    assertThat(effect.populationN()).isEqualTo(12);
    assertThat(effect.controlN()).isEqualTo(12);
    assertThat(effect.popMedianAbsorption()).isNotNull();
    assertThat(effect.ctrlMedianAbsorption()).isNotNull();
    // Population absorbs more than control.
    assertThat(effect.popMedianAbsorption()).isGreaterThan(effect.ctrlMedianAbsorption());
    // Cliff's delta should be positive (population > control).
    assertThat(effect.cliffsDelta()).isNotNull();
    assertThat(effect.cliffsDelta()).isGreaterThan(0);
    // Verdict should reflect a meaningful effect.
    assertThat(effect.verdict()).isNotEqualTo("INSUFFICIENT_EVIDENCE");
    assertThat(effect.verdict()).isNotEqualTo("NO_SIGNAL");
  }

  @Test
  void insufficientEvidenceWhenFewerThanTenPairsPerGroup() {
    // Only 5 population pairs — below MIN_GROUP_SIZE.
    int sloc = 200;
    java.util.Map<String, Integer> serverSloc = new java.util.LinkedHashMap<>();
    List<PairScore> scores = new java.util.ArrayList<>();
    for (int i = 0; i < 5; i++) {
      String server = "pkg.Dec" + i;
      serverSloc.put(server, sloc);
      scores.add(makeScore("pkg.C" + i, server, 0.9, sloc));
    }
    // 5 control pairs.
    for (int i = 0; i < 5; i++) {
      String server = "pkg.Plain" + i;
      serverSloc.put(server, sloc);
      scores.add(makeScore("pkg.Ctrl" + i, server, 0.5, sloc));
    }

    java.util.Map<PatternRole, java.util.Set<String>> roles = new java.util.EnumMap<>(PatternRole.class);
    roles.put(PatternRole.DECORATOR, new java.util.LinkedHashSet<>());
    for (int i = 0; i < 5; i++) {
      roles.get(PatternRole.DECORATOR).add("pkg.Dec" + i);
    }
    List<PatternInstance> patterns =
        List.of(new PatternInstance(PatternType.DECORATOR, roles));

    List<PatternEffect> effects = analyzer.analyze(scores, patterns, serverSloc);

    assertThat(effects).hasSize(1);
    assertThat(effects.get(0).verdict()).isEqualTo("INSUFFICIENT_EVIDENCE");
  }

  @Test
  void emptyPatternsProducesEmptyEffects() {
    List<PatternEffect> effects =
        analyzer.analyze(List.of(), List.of(), Map.of());
    assertThat(effects).isEmpty();
  }

  @Test
  void controlSkipsServersHoldingAnyRole() {
    // A server holding any role should never appear in the control group.
    int sloc = 200;
    java.util.Map<String, Integer> serverSloc = new java.util.LinkedHashMap<>();
    // 12 population servers with DECORATOR role.
    java.util.Map<PatternRole, java.util.Set<String>> roles = new java.util.EnumMap<>(PatternRole.class);
    roles.put(PatternRole.DECORATOR, new java.util.LinkedHashSet<>());
    List<PairScore> scores = new java.util.ArrayList<>();
    for (int i = 0; i < 12; i++) {
      String server = "pkg.Dec" + i;
      roles.get(PatternRole.DECORATOR).add(server);
      serverSloc.put(server, sloc);
      scores.add(makeScore("pkg.C" + i, server, 0.8, sloc));
    }
    // 12 control servers.
    for (int i = 0; i < 12; i++) {
      String server = "pkg.Plain" + i;
      serverSloc.put(server, sloc);
      scores.add(makeScore("pkg.Ctrl" + i, server, 0.4, sloc));
    }
    // Add a server that holds a DIFFERENT role — should not leak into control.
    String roleServer = "pkg.StratServer";
    serverSloc.put(roleServer, sloc);
    scores.add(makeScore("pkg.StratClient", roleServer, 0.5, sloc));
    java.util.Map<PatternRole, java.util.Set<String>> stratRoles = new java.util.EnumMap<>(PatternRole.class);
    stratRoles.put(PatternRole.CONTEXT, java.util.Set.of(roleServer));
    List<PatternInstance> patterns = List.of(
        new PatternInstance(PatternType.DECORATOR, roles),
        new PatternInstance(PatternType.STRATEGY, stratRoles));

    List<PatternEffect> effects = analyzer.analyze(scores, patterns, serverSloc);

    // Decorator effect: control should be exactly 12 (plain servers only).
    PatternEffect decEffect = effects.stream()
        .filter(e -> e.pattern() == PatternType.DECORATOR)
        .findFirst().orElseThrow();
    assertThat(decEffect.controlN()).isEqualTo(12);
    // StratServer should NOT be in the control.
    assertThat(decEffect.controlN()).isEqualTo(12);
  }

  private PairScore makeScore(String client, String server, double absorption, int sloc) {
    // Build a PropagationMatrix that yields the desired absorption rate.
    // absorptionRate = tn / (tn + fp). We set tn = absorption * 100, fp = (1-absorption) * 100.
    int tn = (int) Math.round(absorption * 100);
    int fp = 100 - tn;
    PropagationMatrix headline = new PropagationMatrix(10, fp, tn, 5, 15);
    PropagationMatrix primary = new PropagationMatrix(5, fp, tn, 2, 7);
    PropagationMatrix secondary = new PropagationMatrix(5, fp / 2, tn / 2, 3, 8);
    var matrices = Map.of(Duration.ofDays(14), headline);
    double ptr = secondary.total() == 0 ? 0 : (double)(secondary.tp() + secondary.fn()) / secondary.total();
    return new PairScore(
        new PairKey(client, server),
        matrices,
        Duration.ofDays(14),
        10, // clientMethodCount
        0.0, // sumImplAlpha
        0.0, // sumIfaceAlpha
        5, // usedApiSurfaceSize
        0.0, // implAccessRatio
        "abc123", // edgeBirthSha
        20, // freqClient
        20, // freqServer
        5, // support
        0.25, // confClientToServer
        0.25, // confServerToClient
        null, // reactionLag
        0.1, // p0
        2.0, // expectedFp
        2.5, // lift
        0.05, // pValue
        primary,
        secondary,
        ptr, // passThroughRate
        1.0 - ptr); // dampingFactor
  }
}
