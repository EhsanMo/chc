package chc.propagation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class PropagationMatrixTest {

  @Test
  void derivedRatesMatchTheScoringModel() {
    PropagationMatrix matrix = new PropagationMatrix(2, 1, 3, 4, 3);

    assertThat(matrix.total()).isEqualTo(10);
    assertThat(matrix.coChangeTruth()).isEqualTo(3); // tp + fp = 2 + 1
    assertThat(matrix.absorptionRate()).isCloseTo(0.75, within(1e-9)); // 3/(3+1)
    assertThat(matrix.hidingCapacity()).isCloseTo(0.4, within(1e-9)); // (3+1)/10
    assertThat(matrix.leakRate()).isCloseTo(0.1, within(1e-9)); // 1/10
    assertThat(matrix.exposureRate()).isCloseTo(0.6, within(1e-9)); // (2+4)/10
    assertThat(matrix.shield()).isCloseTo(0.2, within(1e-9)); // (3-1)/10
  }

  @Test
  void emptyMatrixRatesAreNullNotZero() {
    PropagationMatrix matrix = new PropagationMatrix(0, 0, 0, 0, 0);

    assertThat(matrix.coChangeTruth()).isZero();
    assertThat(matrix.absorptionRate()).isNull();
    assertThat(matrix.hidingCapacity()).isNull();
    assertThat(matrix.leakRate()).isNull();
    assertThat(matrix.exposureRate()).isNull();
    assertThat(matrix.shield()).isNull();
  }
}
