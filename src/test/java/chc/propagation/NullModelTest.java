package chc.propagation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import org.junit.jupiter.api.Test;

class NullModelTest {

  @Test
  void computesExpectedLiftAndPValueFromFrequencies() {
    // 100 total commits, client touches 10 (10%), server touches 20 (20%).
    // Under null: p0 = 10/100 = 0.1, expected = 10 * 0.1 = 1.0 co-change.
    // Observed 5 co-changes: lift = 5/1 = 5.0.
    NullModel nm = NullModel.compute(10, 5, 10, 20, 100);

    assertThat(nm.p0()).isCloseTo(0.1, offset(1e-9));
    assertThat(nm.expectedFp()).isCloseTo(1.0, offset(1e-9));
    assertThat(nm.lift()).isCloseTo(5.0, offset(1e-9));
    assertThat(nm.pValue()).isLessThan(0.05); // significant at 0.05
  }

  @Test
  void noisyClientWithHighChurnShowsNonSignificantPValue() {
    // Noisy client: touches 80 out of 100 commits (80% churn).
    // Server touches 20 commits. Under null: p0 = 80/100 = 0.8, expected = 20 * 0.8 = 16.0.
    // Observed 18 co-changes: lift = 18/16 = 1.125, close to expected — not significant.
    NullModel nm = NullModel.compute(20, 18, 80, 20, 100);

    assertThat(nm.p0()).isCloseTo(0.8, offset(1e-9));
    assertThat(nm.expectedFp()).isCloseTo(16.0, offset(1e-9));
    assertThat(nm.lift()).isCloseTo(1.125, offset(1e-9));
    assertThat(nm.pValue()).isGreaterThan(0.05); // NOT significant
  }

  @Test
  void zeroServerCommitsProducesNaNGratuitousPValue() {
    NullModel nm = NullModel.compute(0, 0, 5, 5, 100);
    assertThat(nm.pValue()).isNaN();
    assertThat(nm.lift()).isNaN();
  }

  @Test
  void zeroTotalCommitsProducesNaNGratuitousPValue() {
    NullModel nm = NullModel.compute(10, 5, 5, 5, 0);
    assertThat(nm.pValue()).isNaN();
    assertThat(nm.lift()).isNaN();
  }

  @Test
  void zeroObservedCoChangesWithPositiveExpectationIsNotSignificant() {
    // p0 = 5/100 = 0.05, expected = 10 * 0.05 = 0.5, observed = 0.
    NullModel nm = NullModel.compute(10, 0, 5, 20, 100);

    assertThat(nm.p0()).isCloseTo(0.05, offset(1e-9));
    assertThat(nm.expectedFp()).isCloseTo(0.5, offset(1e-9));
    assertThat(nm.lift()).isCloseTo(0.0, offset(1e-9));
    assertThat(nm.pValue()).isGreaterThan(0.05);
  }

  @Test
  void allServerCommitsCoChangedIsSignificantWhenBaselineIsLow() {
    // p0 = 5/100 = 0.05, expected = 20 * 0.05 = 1.0, observed = 20.
    NullModel nm = NullModel.compute(20, 20, 5, 20, 100);

    assertThat(nm.lift()).isCloseTo(20.0, offset(1e-9));
    assertThat(nm.pValue()).isLessThan(0.01);
  }

  @Test
  void liftIsInfinityWhenExpectedIsZeroButObservedIsPositive() {
    // p0 = 0/100 = 0.0, expected = 10 * 0.0 = 0.0, observed = 3.
    NullModel nm = NullModel.compute(10, 3, 0, 20, 100);

    assertThat(nm.p0()).isCloseTo(0.0, offset(1e-9));
    assertThat(nm.expectedFp()).isCloseTo(0.0, offset(1e-9));
    assertThat(nm.lift()).isEqualTo(Double.POSITIVE_INFINITY);
  }

  @Test
  void liftIsOneWhenExpectedEqualsObserved() {
    // p0 = 50/100 = 0.5, expected = 10 * 0.5 = 5.0, observed = 5.
    NullModel nm = NullModel.compute(10, 5, 50, 50, 100);

    assertThat(nm.lift()).isCloseTo(1.0, offset(1e-9));
  }

  @Test
  void binomialSurvivalMatchesKnownValues() {
    // P(X >= 3) for X ~ Binomial(10, 0.5) ≈ 0.9453125
    double survival = NullModel.binomialSurvival(10, 0.5, 3);
    assertThat(survival).isCloseTo(0.9453125, offset(1e-6));

    // P(X >= 0) = 1.0
    assertThat(NullModel.binomialSurvival(10, 0.5, 0)).isCloseTo(1.0, offset(1e-9));

    // P(X >= 11) for n=10 = 0.0
    assertThat(NullModel.binomialSurvival(10, 0.5, 11)).isCloseTo(0.0, offset(1e-9));
  }
}
