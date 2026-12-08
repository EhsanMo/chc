package chc.report;

import chc.rank.Ranking;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Serializes a {@link Ranking} as {@code ranking.json}: {@code status},
 * {@code usedMetrics}, {@code clientLevelMetrics}, {@code rankLabels}, and {@code rows} (client,
 * server, score, pooledRank, withinClientRank, clientPairs, and each used metric's raw value and
 * oriented percentile). NaN values are written as {@code null}, matching {@link AuditJsonWriter}.
 */
public final class RankingJsonWriter {

  private final ObjectMapper mapper =
      new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

  public void write(Ranking ranking, Path outFile) throws IOException {
    ObjectNode root = mapper.createObjectNode();

    root.put("status", ranking.status().name());

    ArrayNode usedMetrics = root.putArray("usedMetrics");
    ranking.usedMetrics().forEach(usedMetrics::add);

    ArrayNode clientLevelMetrics = root.putArray("clientLevelMetrics");
    ranking.clientLevelMetrics().forEach(clientLevelMetrics::add);

    ObjectNode rankLabels = root.putObject("rankLabels");
    rankLabels.put("pooledRank", Ranking.POOLED_RANK_LABEL);
    rankLabels.put("withinClientRank", Ranking.WITHIN_CLIENT_RANK_LABEL);

    ArrayNode rows = root.putArray("rows");
    for (Ranking.Row row : ranking.rows()) {
      ObjectNode node = mapper.createObjectNode();
      node.put("client", row.client());
      node.put("server", row.server());
      putDoubleOrNull(node, "score", row.score());
      node.put("pooledRank", row.pooledRank());
      node.put("withinClientRank", row.withinClientRank());
      node.put("clientPairs", row.clientPairs());
      ObjectNode metrics = node.putObject("metrics");
      for (var entry : row.metrics().entrySet()) {
        ObjectNode metricNode = metrics.putObject(entry.getKey());
        putDoubleOrNull(metricNode, "raw", entry.getValue().raw());
        putDoubleOrNull(metricNode, "percentile", entry.getValue().percentile());
      }
      rows.add(node);
    }

    mapper.writerWithDefaultPrettyPrinter().writeValue(outFile.toFile(), root);
  }

  private void putDoubleOrNull(ObjectNode node, String field, double value) {
    if (Double.isNaN(value)) {
      node.putNull(field);
    } else {
      node.put(field, value);
    }
  }
}
