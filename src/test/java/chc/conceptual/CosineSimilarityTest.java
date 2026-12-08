package chc.conceptual;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class CosineSimilarityTest {

  @Test
  void identicalVectorsReturnOne() {
    var a = Map.of("x", 1.0, "y", 2.0);
    assertThat(CosineSimilarity.of(a, a)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.0001));
  }

  @Test
  void orthogonalVectorsReturnZero() {
    var a = Map.of("x", 1.0);
    var b = Map.of("y", 1.0);
    assertThat(CosineSimilarity.of(a, b)).isEqualTo(0.0);
  }

  @Test
  void emptyVectorReturnsZero() {
    var a = Map.of("x", 1.0);
    assertThat(CosineSimilarity.of(a, Map.of())).isEqualTo(0.0);
    assertThat(CosineSimilarity.of(Map.of(), a)).isEqualTo(0.0);
  }

  @Test
  void partialOverlapReturnsBetweenZeroAndOne() {
    var a = Map.of("x", 1.0, "y", 1.0);
    var b = Map.of("y", 1.0, "z", 1.0);
    double sim = CosineSimilarity.of(a, b);
    assertThat(sim).isGreaterThan(0.0).isLessThan(1.0);
  }

  @Test
  void handlesAsymmetricOverlap() {
    var a = Map.of("x", 1.0, "y", 1.0);
    var b = Map.of("y", 1.0);
    double sim = CosineSimilarity.of(a, b);
    assertThat(sim).isGreaterThan(0.0);
  }

  @Test
  void precomputedMagnitudeOverloadMatchesTwoArgOverload() {
    var a = Map.of("x", 1.0, "y", 2.0);
    var b = Map.of("y", 1.0, "z", 3.0);

    double sim = CosineSimilarity.of(a, CosineSimilarity.magnitude(a), b, CosineSimilarity.magnitude(b));

    assertThat(sim).isEqualTo(CosineSimilarity.of(a, b));
  }

  @Test
  void precomputedMagnitudeOverloadReturnsZeroForZeroMagnitude() {
    var a = Map.of("x", 1.0);
    assertThat(CosineSimilarity.of(a, 0.0, a, CosineSimilarity.magnitude(a))).isEqualTo(0.0);
  }
}
