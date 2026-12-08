package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BriandRollupTest {

  @Test
  void ancestorPairBucketsIntoAcaicAndDcaecOnly() {
    BriandRollup rollup = BriandRollup.of(RelationshipKind.ANCESTOR, 3, 5, 2);

    assertThat(rollup.acaic()).isEqualTo(3);
    assertThat(rollup.acmic()).isEqualTo(5);
    assertThat(rollup.ammic()).isEqualTo(2);
    assertThat(rollup.dcaec()).isEqualTo(3);
    assertThat(rollup.dcmec()).isEqualTo(5);
    assertThat(rollup.dmmec()).isEqualTo(2);

    assertThat(rollup.ocaic()).isZero();
    assertThat(rollup.ocmic()).isZero();
    assertThat(rollup.ommic()).isZero();
    assertThat(rollup.ocaec()).isZero();
    assertThat(rollup.ocmec()).isZero();
    assertThat(rollup.ommec()).isZero();
  }

  @Test
  void otherPairBucketsIntoOcaicAndOcaecOnly() {
    BriandRollup rollup = BriandRollup.of(RelationshipKind.OTHER, 3, 5, 2);

    assertThat(rollup.ocaic()).isEqualTo(3);
    assertThat(rollup.ocmic()).isEqualTo(5);
    assertThat(rollup.ommic()).isEqualTo(2);
    assertThat(rollup.ocaec()).isEqualTo(3);
    assertThat(rollup.ocmec()).isEqualTo(5);
    assertThat(rollup.ommec()).isEqualTo(2);

    assertThat(rollup.acaic()).isZero();
    assertThat(rollup.acmic()).isZero();
    assertThat(rollup.ammic()).isZero();
    assertThat(rollup.dcaec()).isZero();
    assertThat(rollup.dcmec()).isZero();
    assertThat(rollup.dmmec()).isZero();
  }

  @Test
  void friendAndInverseFriendAreAlwaysZero() {
    BriandRollup ancestor = BriandRollup.of(RelationshipKind.ANCESTOR, 9, 9, 9);
    BriandRollup other = BriandRollup.of(RelationshipKind.OTHER, 9, 9, 9);

    for (BriandRollup rollup : new BriandRollup[] {ancestor, other}) {
      assertThat(rollup.ifcaic()).isZero();
      assertThat(rollup.ifcmic()).isZero();
      assertThat(rollup.ifmmic()).isZero();
      assertThat(rollup.fcaec()).isZero();
      assertThat(rollup.fcmec()).isZero();
      assertThat(rollup.fmmec()).isZero();
    }
  }
}
