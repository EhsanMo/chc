package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PairMetricsCdbcTest {

  @Test
  void cdbcIsClampedAtClientMethodCountWhenWeightsExceedIt() {
    PairMetrics pair = new PairMetrics(new PairKey("c", "s"));
    pair.setClientMethodCount(3);
    pair.addStructuralWeight(3.0, true);
    pair.addStructuralWeight(1.0, false);

    assertThat(pair.cdbc(0.0)).isEqualTo(3.0);
    assertThat(pair.cdbc(1.0)).isEqualTo(3.0);
  }

  @Test
  void cdbcInterpolatesBetweenImplAndIfaceWeightWhenBelowClientMethodCount() {
    PairMetrics pair = new PairMetrics(new PairKey("c", "s"));
    pair.setClientMethodCount(2);
    pair.addStructuralWeight(2.0, false);

    assertThat(pair.cdbc(0.0)).isEqualTo(2.0);
    assertThat(pair.cdbc(0.5)).isEqualTo(1.0);
    assertThat(pair.cdbc(1.0)).isEqualTo(0.0);
  }
}
