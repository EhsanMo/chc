package chc.history;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.PrintStream;
import java.util.Map;

/** Serializes a {@link FilterStackResult} as a single JSON summary object to a {@link PrintStream}. */
public final class HistorySummaryWriter {

  private final ObjectMapper mapper = new ObjectMapper();

  public void write(FilterStackResult result, PrintStream out) throws IOException {
    ObjectNode node = mapper.createObjectNode();
    node.put("totalTransactions", result.inputCount());
    node.put("survivingTransactions", result.survivors().size());

    ObjectNode dropCounts = node.putObject("dropCounts");
    for (Map.Entry<String, Integer> entry : result.dropCounts().entrySet()) {
      dropCounts.put(entry.getKey(), entry.getValue());
    }

    node.put("innerClassEntitiesExcluded", result.innerClassEntitiesExcluded());

    double avgEntities =
        result.survivors().isEmpty()
            ? 0.0
            : result.survivors().stream().mapToInt(t -> t.entities().size()).average().orElse(0.0);
    node.put("avgEntitiesPerSurvivingTransaction", avgEntities);

    out.println(mapper.writeValueAsString(node));
  }
}
