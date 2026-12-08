package chc.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import chc.rank.RankStatus;
import chc.rank.Ranking;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RankingJsonWriterTest {

  private final ObjectMapper mapper = new ObjectMapper();
  private final RankingJsonWriter writer = new RankingJsonWriter();

  @Test
  void writesStatusUsedMetricsAndRowsWithMetricsInInsertionOrder(@TempDir Path tempDir)
      throws Exception {
    Map<String, Ranking.MetricValue> metrics = new LinkedHashMap<>();
    metrics.put("cocc", new Ranking.MetricValue(0.4, 0.5));
    metrics.put("clientMethodCount", new Ranking.MetricValue(3.0, 0.25));
    metrics.put("usedApiSurfaceSize", new Ranking.MetricValue(2.0, 0.75));
    Ranking.Row row = new Ranking.Row("pkg.Client", "pkg.Server", 0.5, 1, 1, 2, metrics);
    Ranking ranking =
        new Ranking(
            RankStatus.RANKED,
            List.of("cocc", "clientMethodCount", "usedApiSurfaceSize"),
            List.of("clientMethodCount"),
            List.of(row));

    Path outFile = tempDir.resolve("ranking.json");
    writer.write(ranking, outFile);
    JsonNode root = mapper.readTree(outFile.toFile());

    assertThat(root.get("status").asText()).isEqualTo("RANKED");
    assertThat(root.get("usedMetrics"))
        .extracting(JsonNode::asText)
        .containsExactly("cocc", "clientMethodCount", "usedApiSurfaceSize");
    assertThat(root.get("clientLevelMetrics"))
        .extracting(JsonNode::asText)
        .containsExactly("clientMethodCount");

    JsonNode rankLabels = root.get("rankLabels");
    assertThat(rankLabels.get("pooledRank").asText()).isEqualTo(Ranking.POOLED_RANK_LABEL);
    assertThat(rankLabels.get("withinClientRank").asText())
        .isEqualTo(Ranking.WITHIN_CLIENT_RANK_LABEL);

    JsonNode rowNode = root.get("rows").get(0);
    assertThat(rowNode.get("client").asText()).isEqualTo("pkg.Client");
    assertThat(rowNode.get("server").asText()).isEqualTo("pkg.Server");
    assertThat(rowNode.get("score").asDouble()).isCloseTo(0.5, within(1e-9));
    assertThat(rowNode.get("pooledRank").asInt()).isEqualTo(1);
    assertThat(rowNode.get("withinClientRank").asInt()).isEqualTo(1);
    assertThat(rowNode.get("clientPairs").asInt()).isEqualTo(2);

    JsonNode metricsNode = rowNode.get("metrics");
    List<String> fieldOrder = new ArrayList<>();
    for (Iterator<String> it = metricsNode.fieldNames(); it.hasNext(); ) {
      fieldOrder.add(it.next());
    }
    assertThat(fieldOrder).containsExactly("cocc", "clientMethodCount", "usedApiSurfaceSize");
    assertThat(metricsNode.get("usedApiSurfaceSize").get("raw").asDouble())
        .isCloseTo(2.0, within(1e-9));
    assertThat(metricsNode.get("usedApiSurfaceSize").get("percentile").asDouble())
        .isCloseTo(0.75, within(1e-9));
  }

  @Test
  void refusedRankingWritesEmptyUsedMetricsAndRows(@TempDir Path tempDir) throws Exception {
    Ranking refused = new Ranking(RankStatus.REFUSED, List.of(), List.of(), List.of());

    Path outFile = tempDir.resolve("ranking.json");
    writer.write(refused, outFile);
    JsonNode root = mapper.readTree(outFile.toFile());

    assertThat(root.get("status").asText()).isEqualTo("REFUSED");
    assertThat(root.get("usedMetrics")).isEmpty();
    assertThat(root.get("clientLevelMetrics")).isEmpty();
    assertThat(root.get("rows")).isEmpty();

    JsonNode rankLabels = root.get("rankLabels");
    assertThat(rankLabels.get("pooledRank").asText()).isEqualTo(Ranking.POOLED_RANK_LABEL);
    assertThat(rankLabels.get("withinClientRank").asText())
        .isEqualTo(Ranking.WITHIN_CLIENT_RANK_LABEL);
  }

  @Test
  void aNaNScoreIsWrittenAsNull(@TempDir Path tempDir) throws Exception {
    Ranking.Row row =
        new Ranking.Row("pkg.Client", "pkg.Server", Double.NaN, 1, 1, 1, Map.of());
    Ranking ranking = new Ranking(RankStatus.RANKED, List.of(), List.of(), List.of(row));

    Path outFile = tempDir.resolve("ranking.json");
    writer.write(ranking, outFile);
    JsonNode root = mapper.readTree(outFile.toFile());

    assertThat(root.get("rows").get(0).get("score").isNull()).isTrue();
  }
}
