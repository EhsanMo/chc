package chc.conceptual;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Computes TF-IDF vectors from per-class term frequency maps. Each class is represented as a
 * sparse vector (Map&lt;String, Double&gt;) over the vocabulary.
 */
public final class TfidfVectorizer {

  private TfidfVectorizer() {}

  /**
   * Computes TF-IDF vectors for all classes.
   *
   * @param termFrequencies per-class term frequency maps (classFqn → term → count)
   * @return per-class TF-IDF vectors (classFqn → term → tfidf weight)
   */
  public static Map<String, Map<String, Double>> vectorize(
      Map<String, Map<String, Integer>> termFrequencies) {
    int n = termFrequencies.size();
    if (n == 0) {
      return Map.of();
    }

    // Collect vocabulary and document frequency for each term
    Map<String, Integer> docFrequency = new LinkedHashMap<>();
    for (Map<String, Integer> terms : termFrequencies.values()) {
      for (String term : terms.keySet()) {
        docFrequency.merge(term, 1, Integer::sum);
      }
    }

    // Compute TF-IDF for each class
    Map<String, Map<String, Double>> vectors = new LinkedHashMap<>();
    for (Map.Entry<String, Map<String, Integer>> entry : termFrequencies.entrySet()) {
      String classFqn = entry.getKey();
      Map<String, Integer> tf = entry.getValue();
      Map<String, Double> vector = new LinkedHashMap<>();

      int maxTf = tf.values().stream().mapToInt(Integer::intValue).max().orElse(1);
      for (Map.Entry<String, Integer> tfEntry : tf.entrySet()) {
        String term = tfEntry.getKey();
        double tfWeight = 0.5 + 0.5 * ((double) tfEntry.getValue() / maxTf); // augmented TF
        double idf = Math.log((double) n / docFrequency.get(term));
        vector.put(term, tfWeight * idf);
      }
      vectors.put(classFqn, vector);
    }
    return vectors;
  }
}
