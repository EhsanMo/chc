package chc.propagation;

import static org.assertj.core.api.Assertions.assertThat;

import chc.history.Transaction;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CoOccurrenceCalculatorTest {

  private final CoOccurrenceCalculator calculator = new CoOccurrenceCalculator();

  private static Transaction touching(String sha, Instant time, String... entities) {
    return new Transaction(sha, "msg", time, 1, List.of(), Set.of(entities), 0);
  }

  @Test
  void supportCountsOnlyTransactionsWhereBothEntitiesAppearTogether() {
    Instant t0 = Instant.parse("2024-01-01T00:00:00Z");
    List<Transaction> survivors =
        List.of(
            touching("both", t0, "pkg.Client", "pkg.Server"),
            touching("clientOnly", t0.plusSeconds(1), "pkg.Client"),
            touching("serverOnly", t0.plusSeconds(2), "pkg.Server"),
            touching("bothAgain", t0.plusSeconds(3), "pkg.Client", "pkg.Server"));

    int support = calculator.support(survivors, "pkg.Client", "pkg.Server");

    assertThat(support).isEqualTo(2);
  }

  @Test
  void confidenceDividesSupportByTheGivenFrequencyAndIsAsymmetric() {
    // support=2, freq(client)=5 -> conf(c=>s)=0.4 ; freq(server)=8 -> conf(s=>c)=0.25.
    assertThat(calculator.confidence(2, 5)).isEqualTo(0.4);
    assertThat(calculator.confidence(2, 8)).isEqualTo(0.25);
  }

  @Test
  void confidenceIsNullRatherThanDividingByZeroWhenFreqIsZero() {
    assertThat(calculator.confidence(0, 0)).isNull();
  }
}
