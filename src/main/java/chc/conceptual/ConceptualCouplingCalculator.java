package chc.conceptual;

import com.github.javaparser.ast.CompilationUnit;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Computes Conceptual Coupling (CoCC) between all ordered (client, server) class pairs in a
 * project. CoCC is the cosine similarity of the TF-IDF vectors of identifiers and comment
 * terms extracted from each class. Range: [0.0, 1.0] where 0.0 means no shared vocabulary.
 *
 * <p>The construct is conceptual coupling (Poshyvanyk and Marcus, "The Conceptual Coupling Metrics
 * for Object-Oriented Systems", ICSM 2006; Poshyvanyk, Marcus, Ferenc and Gyimothy, "Using
 * Information Retrieval Based Coupling Measures for Impact Analysis", Empirical Software
 * Engineering 14(1), 2009). Those papers use latent semantic indexing; this is a simpler TF-IDF
 * cosine over the same kind of vocabulary, so it is a stand-in for the construct, not their metric.
 */
public final class ConceptualCouplingCalculator {

  /**
   * Computes CoCC for every ordered (client, server) pair that appears in the structural graph.
   *
   * @param projectRoot the project root directory
   * @return a map from (client, server) FQN pair to CoCC value in [0.0, 1.0]
   */
  public static Map<PairFqn, Double> compute(Path projectRoot) {
    Map<String, Map<String, Integer>> termFrequencies = TermExtractor.extractAll(projectRoot);
    Map<String, Map<String, Double>> vectors = TfidfVectorizer.vectorize(termFrequencies);

    Set<PairFqn> allPairs = new LinkedHashSet<>();
    String[] classNames = vectors.keySet().toArray(new String[0]);
    for (int i = 0; i < classNames.length; i++) {
      for (int j = 0; j < classNames.length; j++) {
        if (i != j) {
          allPairs.add(new PairFqn(classNames[i], classNames[j]));
        }
      }
    }
    return compute(projectRoot, allPairs);
  }

  /**
   * Same as {@link #compute(Path)}, but only computes CoCC for {@code wantedPairs} instead of
   * every ordered pair of classes in the project — O(E) instead of O(N²) when the caller only
   * needs CoCC for pairs that already have a structural edge.
   */
  public static Map<PairFqn, Double> compute(Path projectRoot, Set<PairFqn> wantedPairs) {
    return compute(TermExtractor.extractAll(projectRoot), wantedPairs);
  }

  /**
   * Same as {@link #compute(Path, Set)} over units the caller already parsed (in file-walk
   * order) — the structural graph build holds every unit anyway.
   */
  public static Map<PairFqn, Double> compute(Collection<CompilationUnit> units, Set<PairFqn> wantedPairs) {
    return compute(TermExtractor.extractAll(units), wantedPairs);
  }

  private static Map<PairFqn, Double> compute(
      Map<String, Map<String, Integer>> termFrequencies, Set<PairFqn> wantedPairs) {
    Map<String, Map<String, Double>> vectors = TfidfVectorizer.vectorize(termFrequencies);

    Map<String, Double> magnitudes = new LinkedHashMap<>();
    for (Map.Entry<String, Map<String, Double>> entry : vectors.entrySet()) {
      magnitudes.put(entry.getKey(), CosineSimilarity.magnitude(entry.getValue()));
    }

    Map<PairFqn, Double> result = new LinkedHashMap<>();
    for (PairFqn pair : wantedPairs) {
      Map<String, Double> vecA = vectors.get(pair.client());
      Map<String, Double> vecB = vectors.get(pair.server());
      if (vecA == null || vecB == null) {
        continue;
      }
      double cocc =
          CosineSimilarity.of(vecA, magnitudes.get(pair.client()), vecB, magnitudes.get(pair.server()));
      result.put(pair, cocc);
    }
    return result;
  }

  /**
   * Pair key using FQN strings, suitable for map lookups during wiring.
   */
  public record PairFqn(String client, String server) {}
}
