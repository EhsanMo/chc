package chc.conceptual;

import java.util.Map;
import java.util.Set;

/**
 * Computes cosine similarity between two sparse vectors (Map&lt;String, Double&gt;).
 */
public final class CosineSimilarity {

  private CosineSimilarity() {}

  /**
   * Returns the cosine similarity between vectors a and b, in [0.0, 1.0].
   * Returns 0.0 if either vector is empty or has zero magnitude.
   */
  public static double of(Map<String, Double> a, Map<String, Double> b) {
    return of(a, magnitude(a), b, magnitude(b));
  }

  /**
   * Same as {@link #of(Map, Map)}, but takes each vector's precomputed magnitude instead of
   * recomputing it — for callers that compute cosine similarity between the same vectors
   * repeatedly (e.g. once per pair across a corpus) and can hoist the magnitude computation out
   * of that loop.
   */
  public static double of(Map<String, Double> a, double magA, Map<String, Double> b, double magB) {
    if (a.isEmpty() || b.isEmpty() || magA == 0.0 || magB == 0.0) {
      return 0.0;
    }
    // Iterate over the smaller set for efficiency
    Map<String, Double> smaller = a.size() <= b.size() ? a : b;
    Map<String, Double> larger = a.size() <= b.size() ? b : a;

    double dot = 0.0;
    for (Map.Entry<String, Double> entry : smaller.entrySet()) {
      Double otherVal = larger.get(entry.getKey());
      if (otherVal != null) {
        dot += entry.getValue() * otherVal;
      }
    }
    if (dot == 0.0) {
      return 0.0;
    }

    return dot / (magA * magB);
  }

  public static double magnitude(Map<String, Double> vector) {
    double sum = 0.0;
    for (double v : vector.values()) {
      sum += v * v;
    }
    return Math.sqrt(sum);
  }
}
