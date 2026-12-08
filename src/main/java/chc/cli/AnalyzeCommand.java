package chc.cli;

import chc.report.ReportHtmlWriter;
import chc.report.ReportJsonWriter;
import chc.score.AnalysisReport;
import chc.score.RepoScorer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * Wires the structural graph, filtered history, atomic-change differ, and hidden/exposed
 * classifier + co-change join into a per-pair coupling scorecard, written as JSON + HTML.
 */
@Command(
    name = "analyze",
    description = "Score every (client, server) pair's coupling and write a JSON + HTML report.")
public final class AnalyzeCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a directory containing Java source and a git repo.")
  private Path root;

  @Option(names = {"-o", "--out"}, description = "Output directory for report.json/report.html.")
  private Path outDir = Path.of("chc-report");

  @Override
  public Integer call() throws IOException {
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }

    try {
      AnalysisReport report = new RepoScorer().analyze(root);

      Files.createDirectories(outDir);
      Path jsonFile = outDir.resolve("report.json");
      Path htmlFile = outDir.resolve("report.html");
      new ReportJsonWriter().write(report, jsonFile);
      new ReportHtmlWriter().write(report, htmlFile);

      System.out.println(jsonFile);
      System.out.println(htmlFile);
      return 0;
    } catch (Exception e) {
      System.err.println("Failed to analyze " + root + ": " + e.getMessage());
      return 1;
    }
  }
}
