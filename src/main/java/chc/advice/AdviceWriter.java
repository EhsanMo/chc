package chc.advice;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Writes an {@link AdviceReport} as {@code advice.json} and a top-N readable {@code advice.md}. */
public final class AdviceWriter {

  static final int TOP_N = 15;

  private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

  public void write(AdviceReport report, Path outDir) throws IOException {
    mapper.writeValue(outDir.resolve("advice.json").toFile(), report);
    Files.writeString(outDir.resolve("advice.md"), markdown(report));
  }

  /**
   * Builds advice for an audit directory and writes it there. The files are produced in a scratch
   * directory and moved into place, so no reader sees a partial advice.json.
   */
  public static void writeAtomically(Path auditDir) throws IOException {
    Path scratch = Files.createTempDirectory(auditDir, "advice-");
    try {
      new AdviceWriter().write(new AdviceBuilder().build(auditDir), scratch);
      for (String name : List.of("advice.json", "advice.md")) {
        Files.move(scratch.resolve(name), auditDir.resolve(name), StandardCopyOption.ATOMIC_MOVE);
      }
    } finally {
      for (String name : List.of("advice.json", "advice.md")) {
        Files.deleteIfExists(scratch.resolve(name));
      }
      Files.deleteIfExists(scratch);
    }
  }

  static String markdown(AdviceReport report) {
    StringBuilder sb = new StringBuilder();
    List<AdviceReport.Card> cards = report.cards();
    sb.append("# Refactoring advice: ").append(report.repo()).append("\n\n");
    sb.append("Top ")
        .append(Math.min(TOP_N, cards.size()))
        .append(" of ")
        .append(cards.size())
        .append(" cards, by priority. Percentile = share of classes at or below the value.\n");
    sb.append("Balance = strength x volatility x (0.5 + 0.5 x distance).\n\n");
    sb.append("Predictive holdout metrics: ")
        .append(String.join(", ", report.predictiveMetrics()))
        .append("\n\n");

    int rank = 1;
    for (AdviceReport.Card card : cards.subList(0, Math.min(TOP_N, cards.size()))) {
      sb.append("## ").append(rank++).append(". `").append(card.entity()).append("`\n\n");
      sb.append(String.format(Locale.ROOT, "- Priority %.3f, confidence **%s**\n", card.priority(), card.confidence()));
      for (AdviceReport.Diagnosis d : card.diagnoses()) {
        sb.append("- **").append(d.code()).append("**: ").append(d.move()).append('\n');
      }
      if (!card.hotspotFlags().isEmpty()) {
        sb.append("- Hotspot flags: ").append(String.join(", ", card.hotspotFlags())).append('\n');
      }
      AdviceReport.Balance b = card.balance();
      sb.append(
          String.format(
              Locale.ROOT,
              "- Balance: strength %.2f x volatility %.2f x distance %.2f = %.3f\n",
              b.strength(), b.volatility(), b.distance(), b.score()));
      sb.append("- Key numbers: ").append(keyNumbers(card.evidence())).append("\n\n");
    }
    return sb.toString();
  }

  private static String keyNumbers(AdviceReport.Evidence e) {
    StringBuilder sb = new StringBuilder();
    appendNumber(sb, "lcom", e.lcom(), e.percentiles());
    appendNumber(sb, "wmc", e.wmc(), e.percentiles());
    appendNumber(sb, "rfc", e.rfc(), e.percentiles());
    appendNumber(sb, "cbo", e.cbo(), e.percentiles());
    appendNumber(sb, "ca", e.ca(), e.percentiles());
    appendNumber(sb, "ce", e.ce(), e.percentiles());
    appendNumber(sb, "publicApiSurface", e.publicApiSurface(), e.percentiles());
    appendNumber(sb, "vHat", e.vHat(), null);
    appendNumber(sb, "idcNet", e.idcNet(), e.percentiles());
    appendNumber(sb, "outDegree", e.outDegree(), e.percentiles());
    return sb.length() == 0 ? "none" : sb.toString();
  }

  private static void appendNumber(
      StringBuilder sb, String name, Double value, Map<String, Double> percentiles) {
    if (value == null) {
      return;
    }
    if (sb.length() > 0) {
      sb.append(", ");
    }
    sb.append(name).append(' ').append(String.format(Locale.ROOT, "%.2f", value));
    if (percentiles != null && percentiles.containsKey(name)) {
      sb.append(" (p").append(Math.round(percentiles.get(name) * 100)).append(')');
    }
  }
}
