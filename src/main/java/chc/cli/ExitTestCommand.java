package chc.cli;

import chc.exittest.ExitTestHarness;
import chc.exittest.ExitTestHarness.BaselineResult;
import chc.exittest.ExitTestHarness.ExitTestReport;
import chc.rank.CalibrationCard;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * Exit test: calibrates the ranking on a 3-way temporal split and reports precision@20 &mdash;
 * pooled and within-client &mdash; against {@code cbo}, {@code sloc}, past co-change support, and
 * {@code cocc} alone, all measured on a snapshot of the repo at the split's {@code t2}, never at
 * {@code HEAD}. Prints one markdown section to stdout. Run it once per corpus system and assemble
 * the report by hand (deliberately not automated across repos, so an absolute corpus path never
 * ends up in committed code).
 */
@Command(
    name = "exit-test",
    description = "Exit test: precision@20 on a 3-way temporal split, structure at t2.")
public final class ExitTestCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a directory containing Java source and a git repo.")
  private Path root;

  @Option(names = "--cut1", description = "Train/calibration-test boundary, as a fraction of the whole history.")
  private double cut1 = 0.5;

  @Option(names = "--cut2", description = "Calibration-test/eval boundary, as a fraction of the whole history.")
  private double cut2 = 0.75;

  @Option(names = "--dump", description = "Also write every t2 pair's values and eval outcome to this TSV file.")
  private Path dump;

  @Override
  public Integer call() {
    if (!java.nio.file.Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }
    try {
      ExitTestReport report = new ExitTestHarness().run(root, cut1, cut2);
      System.out.println(render(report));
      if (dump != null) {
        java.nio.file.Files.write(dump, tsv(report));
      }
      return 0;
    } catch (Exception e) {
      System.err.println(
          "Failed to exit-test " + root + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
      return 1;
    }
  }

  private static List<String> tsv(ExitTestReport r) {
    List<String> lines = new java.util.ArrayList<>();
    lines.add(String.join("\t",
        "client", "server", "pastSupport", "cold", "evalCoChanges", "p0Score", "cocc",
        "clientMethodCount", "usedApiSurfaceSize", "serverCbo", "serverSloc", "implAccessRatio",
        "methodInvocationCount", "attributeReferenceCount", "mpc", "icpWeight", "dac",
        "instabilityFactor", "relationshipKind", "dependencyKinds"));
    for (ExitTestHarness.PairRow row : r.pairs()) {
      var m = row.metrics();
      lines.add(String.join("\t",
          m.key().client(), m.key().server(), String.valueOf(row.pastSupport()),
          String.valueOf(row.pastSupport() == 0), String.valueOf(row.evalCoChanges()),
          row.p0Score() == null ? "" : String.valueOf(row.p0Score()), String.valueOf(m.cocc()),
          String.valueOf(m.clientMethodCount()), String.valueOf(m.usedApiSurface().size()),
          String.valueOf(row.serverCbo()), String.valueOf(row.serverSloc()),
          String.valueOf(m.implAccessRatio()), String.valueOf(m.methodInvocationCount()),
          String.valueOf(m.attributeReferenceCount()), String.valueOf(m.mpc()),
          String.valueOf(m.icpWeight()), String.valueOf(m.dac()),
          String.valueOf(m.instabilityFactor()), String.valueOf(m.relationshipKind()),
          String.valueOf(m.dependencyKinds())));
    }
    return lines;
  }

  private static String render(ExitTestReport r) {
    StringBuilder sb = new StringBuilder();
    sb.append("## ").append(r.repo().getFileName()).append('\n').append('\n');
    sb.append("- cut1=").append(r.cut1()).append(", cut2=").append(r.cut2()).append('\n');
    sb.append("- t2 commit=").append(r.t2Sha())
        .append(" (train=").append(r.calibration().trainTransactions())
        .append(" txns, calib-test=").append(r.calibration().testTransactions())
        .append(" txns, eval=").append(r.evalTransactions()).append(" txns)\n");
    CalibrationCard card = r.calibrationCard();
    sb.append("- calibration card: status=").append(card.status())
        .append(", candidates=").append(card.candidates()).append('\n');
    sb.append("- clients (at t2): ").append(r.totalClients()).append(" total, ")
        .append(r.clientsUnderK()).append(" with fewer than 20 pairs of their own (caveat: "
            + "within-client precision approaches \"select nearly everything\" when this is "
            + "most clients)").append('\n').append('\n');
    sb.append("| ranking | selected | hits | precision@20 |\n");
    sb.append("|---|---|---|---|\n");
    for (BaselineResult b :
        List.of(
            r.p0Pooled(), r.p0WithinClient(), r.cbo(), r.sloc(), r.pastCoChangeSupport(),
            r.coccAlone())) {
      sb.append("| ").append(b.name()).append(" | ").append(b.selected()).append(" | ")
          .append(b.hits()).append(" | ")
          .append(b.precisionAt20() == null ? "N/A" : String.format("%.2f", b.precisionAt20()))
          .append(" |\n");
    }
    ExitTestHarness.ColdStart cold = r.coldStart();
    sb.append('\n').append("### Cold start (no co-change before t2)\n\n");
    sb.append("- ").append(cold.pairs()).append(" pairs, ").append(cold.positives())
        .append(" co-change in the eval window; base rate ")
        .append(cold.baseRate() == null ? "N/A" : String.format("%.3f", cold.baseRate()))
        .append('\n').append('\n');
    sb.append("| ranking | selected | hits | precision@20 | AUC |\n");
    sb.append("|---|---|---|---|---|\n");
    for (ExitTestHarness.ColdResult c : cold.rankings()) {
      BaselineResult b = c.atK();
      sb.append("| ").append(b.name()).append(" | ").append(b.selected()).append(" | ")
          .append(b.hits()).append(" | ")
          .append(b.precisionAt20() == null ? "N/A" : String.format("%.2f", b.precisionAt20()))
          .append(" | ").append(c.auc() == null ? "N/A" : String.format("%.3f", c.auc()))
          .append(" |\n");
    }
    return sb.toString();
  }
}
