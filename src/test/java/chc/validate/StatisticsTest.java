package chc.validate;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StatisticsTest {

  @Test
  void spearmanIsOneForAPerfectMonotoneIncreasingPair() {
    double[] x = {1, 2, 3, 4};
    double[] y = {10, 20, 30, 40};
    assertThat(Statistics.spearman(x, y)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-9));
  }

  @Test
  void spearmanIsMinusOneForAPerfectMonotoneDecreasingPair() {
    double[] x = {1, 2, 3, 4};
    double[] y = {40, 30, 20, 10};
    assertThat(Statistics.spearman(x, y)).isCloseTo(-1.0, org.assertj.core.data.Offset.offset(1e-9));
  }

  @Test
  void spearmanAveragesRanksWithinTiedBlocks() {
    double[] x = {1, 1, 2, 3};
    double[] y = {1, 2, 2, 3};
    assertThat(Statistics.spearman(x, y)).isCloseTo(0.8333333333, org.assertj.core.data.Offset.offset(1e-9));
  }

  @Test
  void spearmanIsNaNWithFewerThanTwoPoints() {
    assertThat(Statistics.spearman(new double[] {1}, new double[] {1})).isNaN();
    assertThat(Statistics.spearman(new double[] {}, new double[] {})).isNaN();
  }

  @Test
  void spearmanRejectsMismatchedLengths() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> Statistics.spearman(new double[] {1, 2}, new double[] {1}))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aucIsOneForPerfectSeparation() {
    double[] scores = {1, 2, 3, 4};
    boolean[] labels = {false, false, true, true};
    assertThat(Statistics.auc(scores, labels)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-9));
  }

  @Test
  void aucIsZeroForInvertedSeparation() {
    double[] scores = {1, 2, 3, 4};
    boolean[] labels = {true, true, false, false};
    assertThat(Statistics.auc(scores, labels)).isCloseTo(0.0, org.assertj.core.data.Offset.offset(1e-9));
  }

  @Test
  void aucHandlesTiesViaAverageRank() {
    double[] scores = {1, 2, 2, 3};
    boolean[] labels = {false, true, false, true};
    assertThat(Statistics.auc(scores, labels)).isCloseTo(0.875, org.assertj.core.data.Offset.offset(1e-9));
  }

  @Test
  void aucIsNaNWithoutBothClasses() {
    assertThat(Statistics.auc(new double[] {1, 2}, new boolean[] {true, true})).isNaN();
    assertThat(Statistics.auc(new double[] {1, 2}, new boolean[] {false, false})).isNaN();
  }
}
