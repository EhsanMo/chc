package chc.sgc;

import static org.assertj.core.api.Assertions.assertThat;

import chc.patterns.PatternDetector;
import chc.patterns.PatternInstance;
import chc.patterns.PatternRole;
import chc.patterns.PatternType;
import chc.structure.PairMetrics;
import chc.structure.StructuralFixture;
import chc.structure.StructuralGraphBuilder;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PatternUpgradeTest {

  private static PatternInstance instance(PatternType type, PatternRole role, String fqn) {
    return new PatternInstance(type, Map.of(role, Set.of(fqn)));
  }

  @Test
  void emptyPatternSetLeavesEveryGradeUnchanged() {
    PatternUpgrade upgrade = PatternUpgrade.from(List.of());
    for (int g = 1; g <= SgcProfile.GRADES; g++) {
      assertThat(upgrade.upgrade(g, "com.example.Server")).isEqualTo(g);
    }
  }

  @Test
  void adapterAndDecoratorServersCapAtOne() {
    PatternUpgrade upgrade =
        PatternUpgrade.from(
            List.of(
                instance(PatternType.ADAPTER, PatternRole.ADAPTER, "a.Adapter"),
                instance(PatternType.DECORATOR, PatternRole.DECORATOR, "a.Decorator")));
    for (String fqn : List.of("a.Adapter", "a.Decorator")) {
      assertThat(upgrade.ceilingFor(fqn)).isEqualTo(1);
      assertThat(upgrade.upgrade(5, fqn)).isEqualTo(1);
      assertThat(upgrade.upgrade(1, fqn)).isEqualTo(1);
    }
  }

  @Test
  void bridgeAbstractionAndFlyweightFactoryServersCapAtTwo() {
    PatternUpgrade upgrade =
        PatternUpgrade.from(
            List.of(
                instance(PatternType.BRIDGE, PatternRole.ABSTRACTION, "a.Abstraction"),
                instance(PatternType.FLYWEIGHT, PatternRole.FLYWEIGHT_FACTORY, "a.Factory")));
    for (String fqn : List.of("a.Abstraction", "a.Factory")) {
      assertThat(upgrade.ceilingFor(fqn)).isEqualTo(2);
      assertThat(upgrade.upgrade(5, fqn)).isEqualTo(2);
      assertThat(upgrade.upgrade(3, fqn)).isEqualTo(2);
    }
  }

  @Test
  void upgradeNeverWorsensAGradeAlreadyBetterThanTheCeiling() {
    PatternUpgrade upgrade =
        PatternUpgrade.from(List.of(instance(PatternType.BRIDGE, PatternRole.ABSTRACTION, "a.A")));
    assertThat(upgrade.upgrade(1, "a.A")).isEqualTo(1);
  }

  @Test
  void nonShieldingRolesDoNotCap() {
    // Wrapper-side only: the *wrapped* class (ADAPTEE, IMPLEMENTOR, COMPONENT) gets no shield.
    PatternUpgrade upgrade =
        PatternUpgrade.from(
            List.of(
                instance(PatternType.ADAPTER, PatternRole.ADAPTEE, "a.Adaptee"),
                instance(PatternType.BRIDGE, PatternRole.IMPLEMENTOR, "a.Impl"),
                instance(PatternType.DECORATOR, PatternRole.COMPONENT, "a.Component"),
                instance(PatternType.STRATEGY, PatternRole.CONTEXT, "a.Context")));
    for (String fqn : List.of("a.Adaptee", "a.Impl", "a.Component", "a.Context")) {
      assertThat(upgrade.ceilingFor(fqn)).isEqualTo(SgcProfile.GRADES);
      assertThat(upgrade.upgrade(5, fqn)).isEqualTo(5);
    }
  }

  @Test
  void aClassInSeveralShieldingRolesTakesTheStrongestCeiling() {
    PatternUpgrade upgrade =
        PatternUpgrade.from(
            List.of(
                instance(PatternType.BRIDGE, PatternRole.ABSTRACTION, "a.Both"),
                instance(PatternType.ADAPTER, PatternRole.ADAPTER, "a.Both")));
    assertThat(upgrade.ceilingFor("a.Both")).isEqualTo(1);
  }

  @Test
  void aShieldingRoleUnderADifferentPatternTypeDoesNotInheritItsCeiling() {
    // ABSTRACTION shields only as Bridge's front-facing role. Bridge and Strategy already share a
    // detector shape, so a later detector reusing the role must not silently earn Bridge's ceiling.
    PatternUpgrade upgrade =
        PatternUpgrade.from(
            List.of(
                instance(PatternType.STRATEGY, PatternRole.ABSTRACTION, "a.NotABridge"),
                instance(PatternType.FACADE, PatternRole.ADAPTER, "a.NotAnAdapter")));
    assertThat(upgrade.ceilingFor("a.NotABridge")).isEqualTo(SgcProfile.GRADES);
    assertThat(upgrade.ceilingFor("a.NotAnAdapter")).isEqualTo(SgcProfile.GRADES);
    assertThat(upgrade.isEmpty()).isTrue();
  }

  /**
   * The join that the {@code sgcEdgeGradePat} row depends on: {@code PatternDetector} names classes
   * in one FQN alphabet and {@code PairMetrics.key().server()} in another. If they ever diverge the
   * ceiling silently never applies, and the row would look correct while being identical to
   * {@code sgcEdgeGrade} — indistinguishable from "no patterns detected".
   */
  @Test
  void detectedRoleFqnsMatchTheServerFqnsOfTheStructuralGraph(@TempDir Path tempDir)
      throws Exception {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/MediaPlayer.java",
            """
            package pkg;
            public interface MediaPlayer { void play(); }
            """)
        .write(
            "pkg/LegacyPlayer.java",
            """
            package pkg;
            public class LegacyPlayer { void playLegacy() {} }
            """)
        .write(
            "pkg/MediaAdapter.java",
            """
            package pkg;
            public class MediaAdapter implements MediaPlayer {
              private LegacyPlayer legacy;
              public void play() { legacy.playLegacy(); }
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private MediaAdapter adapter;
              void go() { adapter.play(); }
            }
            """);

    PatternUpgrade upgrade = PatternUpgrade.from(new PatternDetector().detect(tempDir));
    assertThat(upgrade.isEmpty()).as("fixture must actually produce an adapter").isFalse();

    List<PairMetrics> pairs =
        new StructuralGraphBuilder().build(tempDir).stream().filter(PairMetrics::uses).toList();
    String adapterFqn = "pkg.MediaAdapter";
    assertThat(pairs).extracting(p -> p.key().server()).contains(adapterFqn);
    assertThat(upgrade.ceilingFor(adapterFqn)).isEqualTo(1);
    assertThat(upgrade.upgrade(5, adapterFqn)).isEqualTo(1);
  }

  @Test
  void everyClassInAShieldingRoleIsCapped() {
    PatternInstance twoAdapters =
        new PatternInstance(
            PatternType.ADAPTER,
            Map.of(
                PatternRole.ADAPTER, Set.of("a.One", "a.Two"),
                PatternRole.ADAPTEE, Set.of("a.Target")));
    PatternUpgrade upgrade = PatternUpgrade.from(List.of(twoAdapters));
    assertThat(upgrade.ceilingFor("a.One")).isEqualTo(1);
    assertThat(upgrade.ceilingFor("a.Two")).isEqualTo(1);
    assertThat(upgrade.ceilingFor("a.Target")).isEqualTo(SgcProfile.GRADES);
  }
}
