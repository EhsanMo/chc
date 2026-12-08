package chc.rank;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The full pair ranking {@link CalibratedRanker} produces from one {@link CalibrationCard}.
 * {@code rows} is empty whenever {@code status}
 * is {@link RankStatus#REFUSED} — no candidate was usable, so no pair score is fabricated.
 *
 * @param status carried over from the card that produced this ranking
 * @param usedMetrics the candidate names actually scored (a subset of the card's fixed list, in
 *     card order)
 * @param clientLevelMetrics the subset of {@code usedMetrics} that is constant within a client
 *     — empty when refused
 * @param rows one row per pair, sorted by {@link Row#score()} descending, empty when refused
 */
public record Ranking(
    RankStatus status, List<String> usedMetrics, List<String> clientLevelMetrics, List<Row> rows) {

  /** {@link Row#pooledRank()}'s meaning, for {@code ranking.json}'s {@code rankLabels} and the audit HTML. */
  public static final String POOLED_RANK_LABEL =
      "Position among all (client, server) pairs in this repo, by score; ties broken by client "
          + "then server.";

  /** {@link Row#withinClientRank()}'s meaning, for {@code ranking.json}'s {@code rankLabels} and the audit HTML. */
  public static final String WITHIN_CLIENT_RANK_LABEL =
      "Position among this client's own dependencies, by the same score; equal scores share a "
          + "rank. Client-level metrics (clientLevelMetrics) do not change it. Gated by the "
          + "pooled holdout verdicts only: within-client predictive power is not calibrated per "
          + "repo.";

  public Ranking {
    usedMetrics = List.copyOf(usedMetrics);
    clientLevelMetrics = List.copyOf(clientLevelMetrics);
    rows = List.copyOf(rows);
  }

  /**
   * One ranked pair. {@code score} is the equal-weight mean of {@code metrics}' oriented
   * percentiles; {@code pooledRank} is the 1-based position in the pooled (not per-client)
   * ordering; {@code withinClientRank} is the 1-based competition rank ("1224") among this pair's
   * client's own pairs, by the same {@code score}; {@code clientPairs} is that client's pair
   * count.
   *
   * @param metrics per used metric name, its raw current-snapshot value and oriented percentile,
   *     in {@code usedMetrics} order
   */
  public record Row(
      String client,
      String server,
      double score,
      int pooledRank,
      int withinClientRank,
      int clientPairs,
      Map<String, MetricValue> metrics) {

    public Row {
      metrics = Collections.unmodifiableMap(new LinkedHashMap<>(metrics));
    }
  }

  /**
   * @param raw the current-snapshot value ({@link CalibratedRanker}'s extractor output, before
   *     ranking)
   * @param percentile the metric's oriented percentile rank in {@code [0.0, 1.0]}
   */
  public record MetricValue(double raw, double percentile) {}
}
