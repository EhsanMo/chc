package chc.report;

import static org.assertj.core.api.Assertions.assertThat;

import chc.history.FilterStackResult;
import chc.propagation.PropagationMatrix;
import chc.score.AnalysisReport;
import chc.score.PairScore;
import chc.score.RepoScorer;
import chc.structure.PairKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReportHtmlWriterTest {

  private final ReportHtmlWriter writer = new ReportHtmlWriter();

  @Test
  void rendersPairFqnsHeadlineRatesAndDeferredScalarLabels() throws Exception {
    PairKey key = new PairKey("pkg.Client", "pkg.Server");
    Map<Duration, PropagationMatrix> matrices =
        Map.of(
            Duration.ZERO, new PropagationMatrix(0, 0, 0, 0, 0),
            RepoScorer.HEADLINE_WINDOW, new PropagationMatrix(2, 0, 1, 0, 2));
    PairScore score =
        new PairScore(
            key, matrices, RepoScorer.HEADLINE_WINDOW, 3, 2.5, 1.5, 4, 0.75, "sha1", 5, 8, 2,
            0.4, 0.25, null, 0.0625, 0.3125, 6.4, 0.03125,
            null, null, null, null);
    FilterStackResult historySummary =
        new FilterStackResult(List.of(), Map.of("merge-commit", 2), 10, 5L);
    AnalysisReport report =
        new AnalysisReport(Path.of("/some/repo"), historySummary, List.of(score));

    Path outFile = Files.createTempFile("chc-report-", ".html");
    writer.write(report, outFile);
    String html = Files.readString(outFile);

    assertThat(html).contains("pkg.Client");
    assertThat(html).contains("pkg.Server");
    assertThat(html).contains("/some/repo");
    assertThat(html).contains("sha1");
    assertThat(html).contains("not yet computed");
    assertThat(html).contains("CDBC");
    assertThat(html).contains("DS_S");
  }

  @Test
  void zeroDenominatorRatesRenderAsEmDash() throws Exception {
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

    Path outFile = Files.createTempFile("chc-report-", ".html");
    writer.write(report, outFile);
    String html = Files.readString(outFile);

    assertThat(html).contains("&mdash;");
    assertThat(html).contains("pkg.A");
    assertThat(html).contains("pkg.B");
  }
}
