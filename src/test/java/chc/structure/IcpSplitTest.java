package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IcpSplitTest {

  @Test
  void ancestorPairIsAllInheritanceIcp() {
    IcpSplit split = IcpSplit.of(RelationshipKind.ANCESTOR, 7);

    assertThat(split.ihIcp()).isEqualTo(7);
    assertThat(split.nihIcp()).isZero();
  }

  @Test
  void otherPairIsAllNonInheritanceIcp() {
    IcpSplit split = IcpSplit.of(RelationshipKind.OTHER, 7);

    assertThat(split.ihIcp()).isZero();
    assertThat(split.nihIcp()).isEqualTo(7);
  }

  @Test
  void ihIcpPlusNihIcpAlwaysEqualsIcpWeight() {
    for (RelationshipKind kind : RelationshipKind.values()) {
      for (int weight : new int[] {0, 1, 42}) {
        IcpSplit split = IcpSplit.of(kind, weight);
        assertThat(split.ihIcp() + split.nihIcp()).isEqualTo(weight);
      }
    }
  }
}
