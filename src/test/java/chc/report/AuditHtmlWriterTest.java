package chc.report;

import static org.assertj.core.api.Assertions.assertThat;

import chc.idc.VolatilityTable;
import chc.rank.CalibrationCard;
import chc.rank.RankStatus;
import chc.rank.Ranking;
import chc.validate.Scorecard;
import chc.validate.TemporalSplit;
import chc.validate.Verdict;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link AuditHtmlWriter}'s new "Calibrated ranking" section: the calibration card renders regardless of status, and the pair list either truncates to
 * the top 20 pooled-order rows or, when refused, prints the refusal sentence with no pair table.
 */
class AuditHtmlWriterTest {

  @TempDir Path tempDir;

  private static final TemporalSplit.Summary HOLDOUT =
      new TemporalSplit.Summary(0.7, Instant.parse("2021-06-01T00:00:00Z"), 70, 30);

  private AuditReport reportWith(CalibrationCard card, Ranking ranking) {
    return new AuditReport(
        List.of(),
        List.of(),
        List.of(),
        new Scorecard(List.of()),
        List.of(),
        0.0,
        List.of(),
        List.of(),
        VolatilityTable.fromCounts(Map.of(), VolatilityTable.DEFAULT_ALPHA),
        new Scorecard(List.of()),
        HOLDOUT,
        List.of(),
        card,
        ranking,
        List.of());
  }

  @Test
  void rankedReportShowsTheCalibrationCardAndAtMost20PairRows() throws IOException {
    CalibrationCard card =
        new CalibrationCard(
            List.of(
                new CalibrationCard.CandidateRow(
                    "cocc", 0.6, 1, Verdict.PREDICTIVE, 40, true, null),
                new CalibrationCard.CandidateRow(
                    "clientMethodCount", null, null, null, null, false,
                    "row missing from holdout scorecard"),
                new CalibrationCard.CandidateRow(
                    "usedApiSurfaceSize", 0.4, -1, Verdict.NO_SIGNAL, 40, false,
                    "holdout verdict NO_SIGNAL")),
            List.of(new CalibrationCard.ControlRow("cbo", 0.4, -1, Verdict.NO_SIGNAL, 40)),
            RankStatus.RANKED,
            "test rule",
            "test label",
            HOLDOUT);

    // 25 pairs, already in pooled order, so the writer's truncation to 20 is what's on test —
    // not a re-sort it would have to perform itself.
    List<Ranking.Row> rows = new ArrayList<>();
    for (int i = 1; i <= 25; i++) {
      Map<String, Ranking.MetricValue> metrics = new LinkedHashMap<>();
      double score = 1.0 - (i - 1) / 24.0;
      metrics.put("cocc", new Ranking.MetricValue(0.1 * i, score));
      rows.add(
          new Ranking.Row(
              String.format("pkg.Client%02d", i), String.format("pkg.Server%02d", i), score, i, 1,
              1, metrics));
    }
    Ranking ranking = new Ranking(RankStatus.RANKED, List.of("cocc"), List.of(), rows);

    AuditReport report = reportWith(card, ranking);
    Path outFile = tempDir.resolve("audit.html");
    new AuditHtmlWriter().write(report, outFile);
    String html = Files.readString(outFile);

    assertThat(html).contains("Calibrated ranking");
    assertThat(html).contains("test rule");
    assertThat(html).contains("test label");
    assertThat(html).contains("cocc");
    assertThat(html).contains("PREDICTIVE");
    assertThat(html).contains("NO_SIGNAL");
    assertThat(html).contains("row missing from holdout scorecard");
    assertThat(html).contains("named for context, never ranked");
    assertThat(html).contains("cbo");
    assertThat(html).contains("Top 20 pairs");
    assertThat(html).contains(Ranking.POOLED_RANK_LABEL);
    assertThat(html).contains(Ranking.WITHIN_CLIENT_RANK_LABEL);

    for (int i = 1; i <= 20; i++) {
      assertThat(html).contains(String.format("pkg.Client%02d", i));
    }
    for (int i = 21; i <= 25; i++) {
      assertThat(html).doesNotContain(String.format("pkg.Client%02d", i));
    }
  }

  @Test
  void refusedReportShowsRefusalSentenceAndNoPairTable() throws IOException {
    CalibrationCard card =
        new CalibrationCard(
            List.of(
                new CalibrationCard.CandidateRow(
                    "cocc", 0.5, 1, Verdict.NO_SIGNAL, 40, false, "holdout verdict NO_SIGNAL")),
            List.of(),
            RankStatus.REFUSED,
            "test rule",
            "test label",
            HOLDOUT);
    Ranking ranking = new Ranking(RankStatus.REFUSED, List.of(), List.of(), List.of());

    AuditReport report = reportWith(card, ranking);
    Path outFile = tempDir.resolve("audit-refused.html");
    new AuditHtmlWriter().write(report, outFile);
    String html = Files.readString(outFile);

    assertThat(html).contains("Calibrated ranking");
    assertThat(html).contains("Ranking refused");
    assertThat(html).doesNotContain("pairs</h3>");
  }
}
