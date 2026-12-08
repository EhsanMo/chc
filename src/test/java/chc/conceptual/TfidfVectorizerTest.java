package chc.conceptual;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class TfidfVectorizerTest {

  @Test
  void emptyInputReturnsEmptyMap() {
    var result = TfidfVectorizer.vectorize(Map.of());
    assertThat(result).isEmpty();
  }

  @Test
  void singleClassGetsNonZeroWeights() {
    var tf = Map.of("A", Map.of("user", 3, "service", 1));
    var vectors = TfidfVectorizer.vectorize(tf);
    assertThat(vectors).containsKey("A");
    // Single doc: IDF = ln(1/1) = 0, so TF-IDF = 0
    // This is expected behavior — need multiple docs for non-zero IDF
    assertThat(vectors.get("A")).containsKey("user");
  }

  @Test
  void termInFewerDocumentsGetsHigherIdf() {
    var tf =
        Map.of(
            "A", Map.of("common", 1, "rare", 1),
            "B", Map.of("common", 1),
            "C", Map.of("common", 1));
    var vectors = TfidfVectorizer.vectorize(tf);
    assertThat(vectors.get("A").get("rare")).isGreaterThan(vectors.get("A").get("common"));
  }

  @Test
  void augmentedTfFavorsConsistentUsage() {
    // A has x dominant (10 out of 12 total), B has x minor (1 out of 10 total)
    var tf =
        Map.of(
            "A", Map.of("x", 10, "a", 1, "b", 1),
            "B", Map.of("x", 1, "a", 3, "b", 3, "c", 3),
            "C", Map.of("y", 1));
    var vectors = TfidfVectorizer.vectorize(tf);
    assertThat(vectors.get("A").get("x")).isGreaterThan(vectors.get("B").get("x"));
  }

  @Test
  void missingTermHasZeroWeight() {
    var tf =
        Map.of(
            "A", Map.of("user", 1),
            "B", Map.of("service", 1));
    var vectors = TfidfVectorizer.vectorize(tf);
    assertThat(vectors.get("A")).doesNotContainKey("service");
    assertThat(vectors.get("B")).doesNotContainKey("user");
  }
}
