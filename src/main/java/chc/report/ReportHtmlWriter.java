package chc.report;

import chc.history.FilterStackResult;
import chc.propagation.PropagationMatrix;
import chc.score.AnalysisReport;
import chc.score.PairScore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Renders an {@link AnalysisReport} as a single self-contained HTML file (inline CSS, no
 * external assets) — a filter-stack summary block, then one table row per pair showing the
 * headline-window rates and structural context. CDBC/DS_S are explicitly labeled as deferred
 * rather than omitted (see {@code chc.score.PairScore}'s javadoc for why). */
public final class ReportHtmlWriter {

  public void write(AnalysisReport report, Path outFile) throws IOException {
    StringBuilder html = new StringBuilder();
    html.append("<!doctype html><html><head><meta charset=\"utf-8\">");
    html.append("<title>CHC report — ").append(escape(report.repoPath().toString())).append("</title>");
    html.append("<style>")
        .append("body{font-family:sans-serif;margin:2rem;}")
        .append("table{border-collapse:collapse;width:100%;}")
        .append("th,td{border:1px solid #ccc;padding:0.4rem 0.6rem;text-align:right;}")
        .append("th,td:first-child,td:nth-child(2){text-align:left;}")
        .append(".deferred{color:#888;font-style:italic;}")
        .append("</style></head><body>");

    html.append("<h1>CHC report</h1>");
    html.append("<p>Repo: <code>").append(escape(report.repoPath().toString())).append("</code></p>");

    appendHistorySummary(html, report.historySummary());

    html.append("<table><thead><tr>")
        .append("<th>client</th><th>server</th><th>N</th>")
        .append("<th>absorption</th><th>leak</th><th>exposure</th><th>shield</th>")
        .append("<th>clientMethodCount</th><th>usedApiSurface</th><th>implAccessRatio</th>")
        .append("<th>edgeBirthSha</th><th>freqClient</th><th>freqServer</th>")
        .append("<th>support</th><th>conf(c→s)</th><th>conf(s→c)</th>")
        .append("<th>reactionLag</th>")
        .append("<th>p0</th><th>expectedFp</th><th>lift</th><th>pValue</th>")
        .append("<th>CDBC</th><th>DS_S</th>")
        .append("</tr></thead><tbody>");
    for (PairScore score : report.pairScores()) {
      appendPairRow(html, score);
    }
    html.append("</tbody></table>");

    html.append("</body></html>");

    Files.writeString(outFile, html.toString(), StandardCharsets.UTF_8);
  }

  private void appendHistorySummary(StringBuilder html, FilterStackResult history) {
    html.append("<h2>History filter summary</h2><ul>");
    html.append("<li>input transactions: ").append(history.inputCount()).append("</li>");
    html.append("<li>surviving transactions: ").append(history.survivors().size()).append("</li>");
    html.append("<li>inner-class entities excluded: ")
        .append(history.innerClassEntitiesExcluded())
        .append("</li>");
    html.append("<li>drop counts:<ul>");
    history
        .dropCounts()
        .forEach(
            (filter, count) ->
                html.append("<li>")
                    .append(escape(filter))
                    .append(": ")
                    .append(count)
                    .append("</li>"));
    html.append("</ul></li></ul>");
  }

  private void appendPairRow(StringBuilder html, PairScore score) {
    PropagationMatrix headline = score.headline();
    html.append("<tr>")
        .append("<td>").append(escape(score.key().client())).append("</td>")
        .append("<td>").append(escape(score.key().server())).append("</td>")
        .append("<td>").append(headline.total()).append("</td>")
        .append("<td>").append(fmtRate(headline.absorptionRate())).append("</td>")
        .append("<td>").append(fmtRate(headline.leakRate())).append("</td>")
        .append("<td>").append(fmtRate(headline.exposureRate())).append("</td>")
        .append("<td>").append(fmtRate(headline.shield())).append("</td>")
        .append("<td>").append(score.clientMethodCount()).append("</td>")
        .append("<td>").append(score.usedApiSurfaceSize()).append("</td>")
        .append("<td>").append(score.implAccessRatio()).append("</td>")
        .append("<td>").append(score.edgeBirthSha() != null ? escape(score.edgeBirthSha()) : "&mdash;").append("</td>")
        .append("<td>").append(score.freqClient()).append("</td>")
        .append("<td>").append(score.freqServer()).append("</td>")
        .append("<td>").append(score.support()).append("</td>")
        .append("<td>").append(fmtRate(score.confClientToServer())).append("</td>")
        .append("<td>").append(fmtRate(score.confServerToClient())).append("</td>")
        .append("<td>").append(score.reactionLag() != null
            ? "median=" + score.reactionLag().median().toDays() + "d"
            : "&mdash;").append("</td>")
        .append("<td>").append(score.p0()).append("</td>")
        .append("<td>").append(score.expectedFp()).append("</td>")
        .append("<td>").append(fmtRate(score.lift())).append("</td>")
        .append("<td>").append(fmtRate(score.pValue())).append("</td>")
        .append("<td class=\"deferred\">CDBC: not yet computed (needs interface stability k)</td>")
        .append("<td class=\"deferred\">DS_S: not yet computed (needs DLRE_s)</td>")
        .append("</tr>");
  }

  private String fmtRate(Double value) {
    return value != null ? String.valueOf(value) : "&mdash;";
  }

  private String escape(String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
