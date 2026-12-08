package chc.idc;

import static org.assertj.core.api.Assertions.assertThat;

import chc.structure.DependencyKind;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class KappaTest {

  @Test
  void defaultOrderingIsInheritanceOverCompositionOverAssociation() {
    Kappa k = Kappa.DEFAULT;
    assertThat(k.of(DependencyKind.INHERITANCE)).isEqualTo(1.0);
    assertThat(k.of(DependencyKind.INTERFACE_IMPL)).isEqualTo(1.0);
    assertThat(k.of(DependencyKind.FIELD_TYPE)).isLessThan(k.of(DependencyKind.INHERITANCE));
    assertThat(k.of(DependencyKind.PARAM_TYPE)).isLessThan(k.of(DependencyKind.FIELD_TYPE));
    for (DependencyKind kind : DependencyKind.values()) {
      assertThat(k.of(kind)).isBetween(0.0, 1.0);
    }
  }

  @Test
  void edgeKappaIsMaxOverItsKindsAndAssociationWhenUntyped() {
    Kappa k = Kappa.DEFAULT;
    assertThat(k.of(EnumSet.of(DependencyKind.LOCAL_VAR, DependencyKind.FIELD_TYPE)))
        .isEqualTo(k.of(DependencyKind.FIELD_TYPE));
    assertThat(k.of(Set.of())).isEqualTo(k.of(DependencyKind.PARAM_TYPE));
  }

  @Test
  void unitKappaIsOneForEverything() {
    for (DependencyKind kind : DependencyKind.values()) {
      assertThat(Kappa.UNIT.of(kind)).isEqualTo(1.0);
    }
    assertThat(Kappa.UNIT.of(Set.of())).isEqualTo(1.0);
  }
}
