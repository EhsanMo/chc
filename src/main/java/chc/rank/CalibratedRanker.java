package chc.rank;

import chc.rank.Ranking.MetricValue;
import chc.rank.Ranking.Row;
import chc.structure.PairMetrics;
import chc.validate.Statistics;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * Turns a {@link CalibrationCard} and the current structural graph's {@code uses()} pairs into a
 * {@link Ranking}. Values come from the current snapshot
 * — the same extractors {@code chc.validate.ScorecardBuilder#buildEntries} uses for {@code
 * cocc}/{@code clientMethodCount}/{@code usedApiSurfaceSize} — only the gating verdicts and
 * directions come from the holdout. Percentile ranks use {@link Statistics#rank}'s average-rank
 * tie handling, normalised to {@code [0, 1]} and flipped when the card's direction is {@code -1}.
 * A pair's score is the unweighted mean over the used candidates: no parameter is fitted.
 */
public final class CalibratedRanker {

  private static final Map<String, ToDoubleFunction<PairMetrics>> EXTRACTORS =
      Map.of(
          "cocc", PairMetrics::cocc,
          "clientMethodCount", p -> (double) p.clientMethodCount(),
          "usedApiSurfaceSize", p -> (double) p.usedApiSurface().size());

  /**
   * The used candidates that are constant within a client. {@code clientMethodCount} is the
   * client's own method count ({@link PairMetrics#clientMethodCount()}), the same value for every
   * one of a client's pairs — it shifts a client's scores by a constant and never changes their
   * order within the client. Hardcoded, not detected from the data.
   */
  private static final Set<String> CLIENT_LEVEL_METRICS = Set.of("clientMethodCount");

  public Ranking rank(List<PairMetrics> pairs, CalibrationCard card) {
    if (card.status() == RankStatus.REFUSED) {
      return new Ranking(RankStatus.REFUSED, List.of(), List.of(), List.of());
    }

    List<CalibrationCard.CandidateRow> used = card.candidates().stream().filter(CalibrationCard.CandidateRow::used).toList();
    List<String> usedNames = used.stream().map(CalibrationCard.CandidateRow::name).toList();

    int n = pairs.size();
    Map<String, double[]> rawByMetric = new LinkedHashMap<>();
    Map<String, double[]> percentileByMetric = new LinkedHashMap<>();
    for (CalibrationCard.CandidateRow candidate : used) {
      ToDoubleFunction<PairMetrics> extractor = EXTRACTORS.get(candidate.name());
      double[] raw = new double[n];
      for (int i = 0; i < n; i++) {
        raw[i] = extractor.applyAsDouble(pairs.get(i));
      }
      double[] ranks = Statistics.rank(raw);
      double[] percentile = new double[n];
      for (int i = 0; i < n; i++) {
        double p = n == 1 ? 1.0 : (ranks[i] - 1) / (n - 1);
        percentile[i] = candidate.direction() == -1 ? 1.0 - p : p;
      }
      rawByMetric.put(candidate.name(), raw);
      percentileByMetric.put(candidate.name(), percentile);
    }

    List<Row> rows = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      PairMetrics pair = pairs.get(i);
      Map<String, MetricValue> metrics = new LinkedHashMap<>();
      double sum = 0.0;
      for (String name : usedNames) {
        double percentile = percentileByMetric.get(name)[i];
        metrics.put(name, new MetricValue(rawByMetric.get(name)[i], percentile));
        sum += percentile;
      }
      double score = sum / usedNames.size();
      rows.add(new Row(pair.key().client(), pair.key().server(), score, 0, 0, 0, metrics));
    }

    rows.sort(
        Comparator.comparingDouble(Row::score)
            .reversed()
            .thenComparing(Row::client)
            .thenComparing(Row::server));

    List<Row> pooled = new ArrayList<>(rows.size());
    for (int i = 0; i < rows.size(); i++) {
      Row r = rows.get(i);
      pooled.add(new Row(r.client(), r.server(), r.score(), i + 1, 0, 0, r.metrics()));
    }

    List<Row> ranked = withWithinClientRanks(pooled);

    List<String> clientLevelMetrics = usedNames.stream().filter(CLIENT_LEVEL_METRICS::contains).toList();

    return new Ranking(RankStatus.RANKED, usedNames, clientLevelMetrics, ranked);
  }

  /**
   * Fills in {@link Row#withinClientRank()} and {@link Row#clientPairs()}. {@code pooled}
   * must already be sorted by {@link Row#score()} descending (the pooled order), so each client's
   * own pairs appear as a score-descending subsequence of it — no re-sort is needed per client.
   * Ties (exactly equal score) share the lower rank (competition ranking, "1224").
   */
  private List<Row> withWithinClientRanks(List<Row> pooled) {
    Map<String, List<Integer>> indicesByClient = new LinkedHashMap<>();
    for (int i = 0; i < pooled.size(); i++) {
      indicesByClient.computeIfAbsent(pooled.get(i).client(), k -> new ArrayList<>()).add(i);
    }

    Row[] result = new Row[pooled.size()];
    for (List<Integer> indices : indicesByClient.values()) {
      int clientPairs = indices.size();
      int rank = 1;
      for (int pos = 0; pos < indices.size(); pos++) {
        Row r = pooled.get(indices.get(pos));
        if (pos == 0 || pooled.get(indices.get(pos - 1)).score() != r.score()) {
          rank = pos + 1;
        }
        result[indices.get(pos)] =
            new Row(r.client(), r.server(), r.score(), r.pooledRank(), rank, clientPairs, r.metrics());
      }
    }
    return List.of(result);
  }
}
