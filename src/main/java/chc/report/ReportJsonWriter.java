package chc.report;

import chc.history.FilterStackResult;
import chc.propagation.PropagationMatrix;
import chc.propagation.ReactionLagStats;
import chc.score.AnalysisReport;
import chc.score.PairScore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/** Serializes an {@link AnalysisReport} as a single JSON file: repo path, history filter
 * summary (reusing {@link FilterStackResult}'s own fields), and a {@code pairs} array with
 * per-window {@link PropagationMatrix} counts/rates keyed by day-count labels (e.g. {@code
 * "0d"}, {@code "14d"}). */
public final class ReportJsonWriter {

  private final ObjectMapper mapper =
      new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

  public void write(AnalysisReport report, Path outFile) throws IOException {
    ObjectNode root = mapper.createObjectNode();
    root.put("repoPath", report.repoPath().toString());

    FilterStackResult history = report.historySummary();
    ObjectNode historyNode = root.putObject("history");
    historyNode.put("inputCount", history.inputCount());
    historyNode.put("survivingTransactions", history.survivors().size());
    historyNode.put("innerClassEntitiesExcluded", history.innerClassEntitiesExcluded());
    ObjectNode dropCounts = historyNode.putObject("dropCounts");
    history.dropCounts().forEach(dropCounts::put);

    ArrayNode pairs = root.putArray("pairs");
    for (PairScore score : report.pairScores()) {
      pairs.add(describe(score));
    }

    mapper.writerWithDefaultPrettyPrinter().writeValue(outFile.toFile(), root);
  }

  private ObjectNode describe(PairScore score) {
    ObjectNode node = mapper.createObjectNode();
    node.put("client", score.key().client());
    node.put("server", score.key().server());
    node.put("headlineWindow", windowLabel(score.headlineWindow()));
    node.put("clientMethodCount", score.clientMethodCount());
    node.put("sumImplAlpha", score.sumImplAlpha());
    node.put("sumIfaceAlpha", score.sumIfaceAlpha());
    node.put("usedApiSurfaceSize", score.usedApiSurfaceSize());
    node.put("implAccessRatio", score.implAccessRatio());
    putOrNull(node, "edgeBirthSha", score.edgeBirthSha());
    node.put("freqClient", score.freqClient());
    node.put("freqServer", score.freqServer());
    node.put("support", score.support());
    putDoubleOrNull(node, "confClientToServer", score.confClientToServer());
    putDoubleOrNull(node, "confServerToClient", score.confServerToClient());
    node.put("p0", score.p0());
    node.put("expectedFp", score.expectedFp());
    node.put("lift", score.lift());
    node.put("pValue", score.pValue());

    if (score.reactionLag() != null) {
      ObjectNode rl = node.putObject("reactionLag");
      rl.put("reactionCount", score.reactionLag().reactionCount());
      rl.put("medianDays", score.reactionLag().median().toDays());
      rl.put("q3Days", score.reactionLag().q3().toDays());
      rl.put("maxDays", score.reactionLag().max().toDays());
    }

    ObjectNode windows = node.putObject("windows");
    // Sort windows by duration for deterministic output
    score.matrices().entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(
            entry -> windows.set(windowLabel(entry.getKey()), describe(entry.getValue())));
    return node;
  }

  private ObjectNode describe(PropagationMatrix matrix) {
    ObjectNode node = mapper.createObjectNode();
    node.put("tp", matrix.tp());
    node.put("fp", matrix.fp());
    node.put("tn", matrix.tn());
    node.put("fn", matrix.fn());
    node.put("total", matrix.total());
    node.put("coChangeTruth", matrix.coChangeTruth());
    putDoubleOrNull(node, "absorptionRate", matrix.absorptionRate());
    putDoubleOrNull(node, "hidingCapacity", matrix.hidingCapacity());
    putDoubleOrNull(node, "leakRate", matrix.leakRate());
    putDoubleOrNull(node, "exposureRate", matrix.exposureRate());
    putDoubleOrNull(node, "shield", matrix.shield());
    return node;
  }

  private static void putDoubleOrNull(ObjectNode node, String key, Double value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private static void putOrNull(ObjectNode node, String key, String value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private String windowLabel(Duration window) {
    return window.toDays() + "d";
  }
}
