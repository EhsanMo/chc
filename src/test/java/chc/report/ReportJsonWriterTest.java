package chc.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import chc.history.FilterStackResult;
import chc.propagation.PropagationMatrix;
import chc.score.AnalysisReport;
import chc.score.PairScore;
import chc.score.RepoScorer;
import chc.structure.PairKey;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReportJsonWriterTest {

  private final ObjectMapper mapper = new ObjectMapper();
  private final ReportJsonWriter writer = new ReportJsonWriter();

  @Test
  void writesRepoPathFilterSummaryAndPerPairWindowedMatrices() throws Exception {
    PairKey key = new PairKey("pkg.Client", "pkg.Server");
    Map<Duration, PropagationMatrix> matrices =
        Map.of(
            Duration.ZERO, new PropagationMatrix(1, 0, 1, 0, 1),
            Duration.ofDays(14), new PropagationMatrix(1, 1, 0, 0, 2));
    PairScore score =
        new PairScore(
            key, matrices, RepoScorer.HEADLINE_WINDOW, 3, 2.5, 1.5, 4, 0.75, "abc123", 5, 8, 2,
            0.4, 0.25, null, 0.0625, 0.3125, 6.4, 0.03125,
            null, null, null, null);
    FilterStackResult historySummary =
        new FilterStackResult(List.of(), Map.of("merge-commit", 2), 10, 5L);
    AnalysisReport report =
        new AnalysisReport(Path.of("/some/repo"), historySummary, List.of(score));

    Path outFile = Files.createTempFile("chc-report-", ".json");
    writer.write(report, outFile);
    JsonNode json = mapper.readTree(outFile.toFile());

    assertThat(json.get("repoPath").asText()).isEqualTo(Path.of("/some/repo").toString());
    assertThat(json.get("history").get("inputCount").asInt()).isEqualTo(10);
    assertThat(json.get("history").get("innerClassEntitiesExcluded").asLong()).isEqualTo(5L);
    assertThat(json.get("history").get("dropCounts").get("merge-commit").asInt()).isEqualTo(2);

    JsonNode pairNode = json.get("pairs").get(0);
    assertThat(pairNode.get("client").asText()).isEqualTo("pkg.Client");
    assertThat(pairNode.get("server").asText()).isEqualTo("pkg.Server");
    assertThat(pairNode.get("headlineWindow").asText()).isEqualTo("14d");
    assertThat(pairNode.get("clientMethodCount").asInt()).isEqualTo(3);
    assertThat(pairNode.get("usedApiSurfaceSize").asInt()).isEqualTo(4);
    assertThat(pairNode.get("implAccessRatio").asDouble()).isEqualTo(0.75);

    // Edge-birth and ROSE fields
    assertThat(pairNode.get("edgeBirthSha").asText()).isEqualTo("abc123");
    assertThat(pairNode.get("freqClient").asInt()).isEqualTo(5);
    assertThat(pairNode.get("freqServer").asInt()).isEqualTo(8);
    assertThat(pairNode.get("support").asInt()).isEqualTo(2);
    assertThat(pairNode.get("confClientToServer").asDouble()).isCloseTo(0.4, within(1e-9));
    assertThat(pairNode.get("confServerToClient").asDouble()).isCloseTo(0.25, within(1e-9));

    // Null-model fields
    assertThat(pairNode.get("p0").asDouble()).isCloseTo(0.0625, within(1e-9));
    assertThat(pairNode.get("expectedFp").asDouble()).isCloseTo(0.3125, within(1e-9));
    assertThat(pairNode.get("lift").asDouble()).isCloseTo(6.4, within(1e-9));
    assertThat(pairNode.get("pValue").asDouble()).isCloseTo(0.03125, within(1e-9));

    // reactionLag absent when null
    assertThat(pairNode.get("reactionLag")).isNull();

    JsonNode windows = pairNode.get("windows");
    assertThat(windows.get("0d").get("tp").asInt()).isEqualTo(1);
    assertThat(windows.get("0d").get("tn").asInt()).isEqualTo(1);
    assertThat(windows.get("0d").get("total").asInt()).isEqualTo(2);
    assertThat(windows.get("14d").get("fp").asInt()).isEqualTo(1);
    assertThat(windows.get("14d").get("absorptionRate").asDouble()).isEqualTo(0.0);
  }

  @Test
  void zeroDenominatorPairRatesAreAbsentFromJson() throws Exception {
    PairKey key = new PairKey("pkg.A", "pkg.B");
    Map<Duration, PropagationMatrix> matrices =
        Map.of(RepoScorer.HEADLINE_WINDOW, new PropagationMatrix(0, 0, 0, 0, 0));
    PairScore score =
        new PairScore(
            key, matrices, RepoScorer.HEADLINE_WINDOW, 0, 0, 0, 0, 0.0, null, 0, 0, 0, null,
            null, null, 0.0, 0.0, Double.NaN, Double.NaN,
            null, null, null, null);
    FilterStackResult history =
        new FilterStackResult(List.of(), Map.of(), 0, 0L);
    AnalysisReport report =
        new AnalysisReport(Path.of("/repo"), history, List.of(score));

    Path outFile = Files.createTempFile("chc-report-", ".json");
    writer.write(report, outFile);
    JsonNode json = mapper.readTree(outFile.toFile());

    JsonNode pairNode = json.get("pairs").get(0);
    // All rates absent from JSON when total is 0
    JsonNode window = pairNode.get("windows").get("14d");
    assertThat(window.get("absorptionRate")).isNull();
    assertThat(window.get("hidingCapacity")).isNull();
    assertThat(window.get("leakRate")).isNull();
    assertThat(window.get("exposureRate")).isNull();
    assertThat(window.get("shield")).isNull();
    // coChangeTruth still present (it's a count, not a rate)
    assertThat(window.get("coChangeTruth").asInt()).isZero();
  }
}
