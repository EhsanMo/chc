package chc.report;

import chc.classmetrics.ClassMetrics;
import chc.hotspot.HotspotFinding;
import chc.idc.IdcScore;
import chc.idc.VolatilityTable;
import chc.patterns.PatternEffect;
import chc.patterns.PatternInstance;
import chc.rank.CalibrationCard;
import chc.rank.RankStatus;
import chc.rank.Ranking;
import chc.validate.ScorecardEntry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/** Renders an {@link AuditReport} as a single self-contained HTML file (inline CSS, no
 * external assets): the calibrated ranking, class metrics, hotspot flags
 * hotspot flags, pattern annotations, the predictor scorecard, and pattern-effect
 * analysis — the parts of the metric catalogue that
 * {@code chc analyze}'s {@code report.html} doesn't cover. */
public final class AuditHtmlWriter {

  public void write(AuditReport report, Path outFile) throws IOException {
    StringBuilder html = new StringBuilder();
    html.append("<!doctype html><html><head><meta charset=\"utf-8\">");
    html.append("<title>CHC audit</title>");
    html.append("<style>")
        .append("body{font-family:sans-serif;margin:2rem;}")
        .append("table{border-collapse:collapse;width:100%;margin-bottom:2rem;}")
        .append("th,td{border:1px solid #ccc;padding:0.4rem 0.6rem;text-align:right;}")
        .append("th,td:first-child{text-align:left;}")
        .append("h2{margin-top:2.5rem;}")
        .append(".verdict-PREDICTIVE{color:#0a7d1e;font-weight:bold;}")
        .append(".verdict-SIZE_CONFOUNDED{color:#b8860b;}")
        .append(".verdict-NO_SIGNAL{color:#888;}")
        .append(".verdict-INSUFFICIENT_EVIDENCE{color:#888;font-style:italic;}")
        .append("</style></head><body>");

    html.append("<h1>CHC audit</h1>");

    appendCalibratedRanking(html, report);
    appendScorecard(html, report);
    appendHoldoutScorecard(html, report);
    appendCoCCPairs(html, report);
    appendIdc(html, report);
    appendVolatility(html, report);
    appendHotspots(html, report);
    appendPatterns(html, report);
    appendPatternEffects(html, report);
    appendClassMetrics(html, report);

    html.append("</body></html>");
    Files.writeString(outFile, html.toString(), StandardCharsets.UTF_8);
  }

  /** Calibration card, then the pair list (or the refusal sentence). */
  private void appendCalibratedRanking(StringBuilder html, AuditReport report) {
    html.append("<h2>Calibrated ranking</h2>");
    appendCalibrationCard(html, report.calibrationCard());
    appendRankingPairs(html, report.ranking());
  }

  private void appendCalibrationCard(StringBuilder html, CalibrationCard card) {
    html.append("<p>status: <strong>").append(card.status().name()).append("</strong>")
        .append(" &mdash; ").append(escape(card.rule())).append("</p>");
    html.append("<p>label: ").append(escape(card.label())).append("</p>");
    var holdout = card.holdout();
    html.append("<p>holdout — cut ").append(fmt(holdout.cut()))
        .append(", cut time ").append(holdout.cutTime() == null ? "n/a" : holdout.cutTime().toString())
        .append(", train transactions ").append(holdout.trainTransactions())
        .append(", test transactions ").append(holdout.testTransactions()).append(".</p>");

    html.append("<table><thead><tr>")
        .append("<th>name</th><th>AUC</th><th>direction</th><th>verdict</th><th>n</th>")
        .append("<th>used</th><th>reason</th>")
        .append("</tr></thead><tbody>");
    for (CalibrationCard.CandidateRow row : card.candidates()) {
      html.append("<tr><td>").append(escape(row.name())).append("</td>")
          .append("<td>").append(fmtNullable(row.auc())).append("</td>")
          .append("<td>")
          .append(row.direction() == null ? "—" : (row.direction() > 0 ? "+" : "−"))
          .append("</td>")
          .append("<td>").append(row.verdict() == null ? "—" : row.verdict().name()).append("</td>")
          .append("<td>").append(row.n() == null ? "—" : row.n().toString()).append("</td>")
          .append("<td>").append(row.used()).append("</td>")
          .append("<td>").append(row.reason() == null ? "—" : escape(row.reason())).append("</td></tr>");
    }
    html.append("</tbody></table>");

    String controlsLine =
        card.controls().stream()
            .map(c -> escape(c.name()) + ": " + c.verdict().name())
            .collect(Collectors.joining(", "));
    html.append("<p>controls (named for context, never ranked): ").append(controlsLine).append("</p>");
  }

  private void appendRankingPairs(StringBuilder html, Ranking ranking) {
    if (ranking.status() == RankStatus.REFUSED) {
      html.append("<p>Ranking refused: no candidate is PREDICTIVE on the holdout, so no pair ")
          .append("scores are written &mdash; see ")
          .append("each candidate's reason in the table above.</p>");
      return;
    }

    List<Ranking.Row> rows = ranking.rows();
    int limit = Math.min(20, rows.size());
    html.append("<h3>Top ").append(limit).append(" pairs</h3>");
    html.append("<table><thead><tr>")
        .append("<th>pooled rank</th><th>within-client rank</th><th>client</th><th>server</th>")
        .append("<th>score</th>");
    for (String metric : ranking.usedMetrics()) {
      html.append("<th>").append(escape(metric)).append("</th>");
    }
    html.append("</tr></thead><tbody>");
    for (int i = 0; i < limit; i++) {
      Ranking.Row row = rows.get(i);
      html.append("<tr><td>").append(row.pooledRank()).append("</td>")
          .append("<td>").append(row.withinClientRank()).append(" of ").append(row.clientPairs())
          .append("</td>")
          .append("<td>").append(escape(row.client())).append("</td>")
          .append("<td>").append(escape(row.server())).append("</td>")
          .append("<td>").append(fmt(row.score())).append("</td>");
      for (String metric : ranking.usedMetrics()) {
        Ranking.MetricValue value = row.metrics().get(metric);
        html.append("<td>").append(value == null ? "—" : fmt(value.raw())).append("</td>");
      }
      html.append("</tr>");
    }
    html.append("</tbody></table>");

    html.append("<p>pooledRank: ").append(escape(Ranking.POOLED_RANK_LABEL)).append("</p>");
    html.append("<p>withinClientRank: ").append(escape(Ranking.WITHIN_CLIENT_RANK_LABEL)).append("</p>");

    if (!ranking.clientLevelMetrics().isEmpty()) {
      html.append("<p>Constant within a client (does not change withinClientRank): ")
          .append(escape(String.join(", ", ranking.clientLevelMetrics()))).append("</p>");
    }
  }

  private void appendScorecard(StringBuilder html, AuditReport report) {
    html.append("<h2>Predictor scorecard</h2>");
    html.append("<table><thead><tr>")
        .append("<th>predictor</th><th>n</th><th>rho</th><th>auc</th><th>dir</th><th>auc|sloc</th>")
        .append("<th>delta-stability</th><th>verdict</th>")
        .append("</tr></thead><tbody>");
    for (ScorecardEntry entry : report.scorecard().entries()) {
      html.append("<tr><td>").append(escape(entry.name())).append("</td>")
          .append("<td>").append(entry.n()).append("</td>")
          .append("<td>").append(fmt(entry.rho())).append("</td>")
          .append("<td>").append(fmt(entry.auc())).append("</td>")
          .append("<td>").append(entry.direction() > 0 ? "+" : "\u2212").append("</td>")
          .append("<td>").append(fmtNullable(entry.aucGivenSloc())).append("</td>")
          .append("<td>").append(fmt(entry.deltaStability())).append("</td>")
          .append("<td class=\"verdict-").append(entry.verdict().name()).append("\">")
          .append(entry.verdict().name()).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private void appendHoldoutScorecard(StringBuilder html, AuditReport report) {
    html.append("<h2>Predictor scorecard \u2014 temporal holdout</h2>");
    var holdout = report.holdout();
    html.append("<p>Volatility, IDC and k estimated on the train window; co-change label drawn ")
        .append("from the test window only \u2014 cut ").append(fmt(holdout.cut()))
        .append(", cut time ").append(holdout.cutTime() == null ? "n/a" : holdout.cutTime().toString())
        .append(", train transactions ").append(holdout.trainTransactions())
        .append(", test transactions ").append(holdout.testTransactions()).append(".</p>");
    html.append("<table><thead><tr>")
        .append("<th>predictor</th><th>n</th><th>rho</th><th>auc</th><th>dir</th><th>auc|sloc</th>")
        .append("<th>delta-stability</th><th>verdict</th>")
        .append("</tr></thead><tbody>");
    for (ScorecardEntry entry : report.scorecardHoldout().entries()) {
      html.append("<tr><td>").append(escape(entry.name())).append("</td>")
          .append("<td>").append(entry.n()).append("</td>")
          .append("<td>").append(fmt(entry.rho())).append("</td>")
          .append("<td>").append(fmt(entry.auc())).append("</td>")
          .append("<td>").append(entry.direction() > 0 ? "+" : "\u2212").append("</td>")
          .append("<td>").append(fmtNullable(entry.aucGivenSloc())).append("</td>")
          .append("<td>").append(fmt(entry.deltaStability())).append("</td>")
          .append("<td class=\"verdict-").append(entry.verdict().name()).append("\">")
          .append(entry.verdict().name()).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private void appendCoCCPairs(StringBuilder html, AuditReport report) {
    html.append("<h2>Conceptual coupling (CoCC)</h2>");
    if (report.coccPairs().isEmpty()) {
      html.append("<p>No CoCC pairs computed.</p>");
      return;
    }
    html.append("<table><thead><tr>")
        .append("<th>client</th><th>server</th><th>CoCC</th>")
        .append("</tr></thead><tbody>");
    for (CoCCPair pair : report.coccPairs()) {
      html.append("<tr><td>").append(escape(pair.client())).append("</td>")
          .append("<td>").append(escape(pair.server())).append("</td>")
          .append("<td>").append(fmt(pair.cocc())).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private void appendIdc(StringBuilder html, AuditReport report) {
    VolatilityTable volatility = report.volatility();
    html.append("<h2>Impact Dependency Coupling (IDC)</h2>");
    html.append("<p>prior p0: ").append(fmt(volatility.p0()))
        .append(", alpha: ").append(fmt(volatility.alpha())).append("</p>");
    if (report.idcScores().isEmpty()) {
      html.append("<p>No IDC scores computed.</p>");
      return;
    }
    html.append("<table><thead><tr>")
        .append("<th>client</th><th>outDegree</th><th>IDC</th><th>IDC (unweighted)</th>")
        .append("<th>shield</th><th>decoupling</th><th>absorbed</th><th>usage</th><th>net</th>")
        .append("</tr></thead><tbody>");
    for (IdcScore score : report.idcScores()) {
      html.append("<tr><td>").append(escape(score.clientFqn())).append("</td>")
          .append("<td>").append(score.outDegree()).append("</td>")
          .append("<td>").append(fmt(score.idc())).append("</td>")
          .append("<td>").append(fmt(score.idcUnweighted())).append("</td>")
          .append("<td>").append(fmt(score.shield())).append("</td>")
          .append("<td>").append(fmt(score.decoupling())).append("</td>")
          .append("<td>").append(fmt(score.absorbed())).append("</td>")
          .append("<td>").append(fmt(score.idcUsage())).append("</td>")
          .append("<td>").append(fmt(score.net())).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private void appendVolatility(StringBuilder html, AuditReport report) {
    VolatilityTable volatility = report.volatility();
    html.append("<h2>Server volatility (v&#770;)</h2>");
    if (volatility.servers().isEmpty()) {
      html.append("<p>No history-derived volatility.</p>");
      return;
    }
    html.append("<table><thead><tr>")
        .append("<th>server</th><th>interfaceChanging</th><th>touching</th><th>v&#770;</th>")
        .append("</tr></thead><tbody>");
    for (String fqn : volatility.servers()) {
      html.append("<tr><td>").append(escape(fqn)).append("</td>")
          .append("<td>").append(volatility.interfaceChanging(fqn)).append("</td>")
          .append("<td>").append(volatility.touching(fqn)).append("</td>")
          .append("<td>").append(fmt(volatility.vHat(fqn))).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private void appendHotspots(StringBuilder html, AuditReport report) {
    html.append("<h2>Hotspots</h2>");
    if (report.hotspots().isEmpty()) {
      html.append("<p>None found.</p>");
      return;
    }
    html.append("<table><thead><tr><th>type</th><th>members</th></tr></thead><tbody>");
    for (HotspotFinding finding : report.hotspots()) {
      html.append("<tr><td>").append(finding.type().name()).append("</td><td>")
          .append(escape(String.join(", ", finding.members()))).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private void appendPatterns(StringBuilder html, AuditReport report) {
    html.append("<h2>Design pattern annotations</h2>");
    if (report.patterns().isEmpty()) {
      html.append("<p>None found.</p>");
      return;
    }
    html.append("<table><thead><tr><th>pattern</th><th>roles</th></tr></thead><tbody>");
    for (PatternInstance instance : report.patterns()) {
      html.append("<tr><td>").append(instance.type().name()).append("</td><td>")
          .append(escape(instance.roles().toString())).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private void appendPatternEffects(StringBuilder html, AuditReport report) {
    html.append("<h2>Pattern-effect analysis</h2>");
    html.append("<p><em>Observational \u2014 not a scoring input (\u00a7G).</em></p>");
    if (report.patternEffects().isEmpty()) {
      html.append("<p>No pattern effects computed.</p>");
      return;
    }
    html.append("<table><thead><tr>")
        .append("<th>pattern</th><th>role</th><th>pop n</th><th>ctrl n</th>")
        .append("<th>pop median</th><th>pop IQR</th><th>ctrl median</th><th>ctrl IQR</th>")
        .append("<th>U</th><th>\u03b4</th><th>verdict</th>")
        .append("</tr></thead><tbody>");
    for (PatternEffect e : report.patternEffects()) {
      html.append("<tr><td>").append(e.pattern().name()).append("</td>")
          .append("<td>").append(e.role().name()).append("</td>")
          .append("<td>").append(e.populationN()).append("</td>")
          .append("<td>").append(e.controlN()).append("</td>")
          .append("<td>").append(fmtNullable(e.popMedianAbsorption())).append("</td>")
          .append("<td>").append(fmtNullable(e.popIqrAbsorption())).append("</td>")
          .append("<td>").append(fmtNullable(e.ctrlMedianAbsorption())).append("</td>")
          .append("<td>").append(fmtNullable(e.ctrlIqrAbsorption())).append("</td>")
          .append("<td>").append(fmtNullable(e.mannWhitneyU())).append("</td>")
          .append("<td>").append(fmtNullable(e.cliffsDelta())).append("</td>")
          .append("<td>").append(escape(e.verdict())).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private void appendClassMetrics(StringBuilder html, AuditReport report) {
    html.append("<h2>Class metrics (B-series)</h2>");
    html.append("<p>CF (coupling factor, system-level): ").append(fmt(report.couplingFactor())).append("</p>");
    html.append("<table><thead><tr>")
        .append("<th>class</th><th>CBO</th><th>CBO'</th><th>RFC</th><th>LCOM</th>")
        .append("<th>WMC</th><th>WMC_cc</th><th>NOC</th><th>DIT</th><th>Ce</th><th>Ca</th><th>I</th>")
        .append("<th>DLRE</th><th>DS</th><th>abstractness</th><th>publicApiSurface</th><th>D</th>")
        .append("</tr></thead><tbody>");
    for (ClassMetrics cm : report.classMetrics()) {
      html.append("<tr><td>").append(escape(cm.classFqn())).append("</td>")
          .append("<td>").append(cm.cbo()).append("</td>")
          .append("<td>").append(cm.cboPrime()).append("</td>")
          .append("<td>").append(cm.rfc()).append("</td>")
          .append("<td>").append(cm.lcom()).append("</td>")
          .append("<td>").append(cm.wmc()).append("</td>")
          .append("<td>").append(cm.wmc_cc()).append("</td>")
          .append("<td>").append(cm.noc()).append("</td>")
          .append("<td>").append(cm.dit()).append("</td>")
          .append("<td>").append(cm.ce()).append("</td>")
          .append("<td>").append(cm.ca()).append("</td>")
          .append("<td>").append(fmt(cm.instability())).append("</td>")
          .append("<td>").append(fmt(cm.dlre())).append("</td>")
          .append("<td>").append(fmt(cm.ds())).append("</td>")
          .append("<td>").append(cm.abstractness().name()).append("</td>")
          .append("<td>").append(cm.publicApiSurface()).append("</td>")
          .append("<td>").append(fmt(cm.d())).append("</td></tr>");
    }
    html.append("</tbody></table>");
  }

  private String fmt(double value) {
    return Double.isNaN(value) ? "—" : String.format("%.3f", value);
  }

  private String fmtNullable(Double value) {
    return value == null ? "—" : fmt(value);
  }

  private String escape(String s) {
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
