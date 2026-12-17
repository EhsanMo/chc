package chc.cli;

import chc.advice.AdviceBuilder;
import chc.advice.AdviceReport;
import chc.advice.AdviceWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command(
    name = "advise",
    description =
        "Turn an audit output directory into ranked refactoring advice (advice.json, advice.md). "
            + "Reads audit.json and graph.jsonl; runs no analysis.")
public final class AdviseCommand implements Callable<Integer> {

  @Parameters(
      index = "0",
      arity = "1",
      paramLabel = "AUDIT_DIR",
      description = "Directory written by chc audit -o.")
  private Path auditDir;

  @Option(
      names = {"-o", "--out"},
      description = "Output directory for advice.json and advice.md (default: the audit directory).")
  private Path outDir;

  @Override
  public Integer call() {
    for (String name : new String[] {"audit.json", "graph.jsonl"}) {
      if (!Files.isRegularFile(auditDir.resolve(name))) {
        System.err.println("Missing " + name + " in " + auditDir);
        return 1;
      }
    }
    Path out = outDir == null ? auditDir : outDir;
    try {
      AdviceReport report = new AdviceBuilder().build(auditDir);
      Files.createDirectories(out);
      new AdviceWriter().write(report, out);
      System.out.println(out.resolve("advice.json"));
      System.out.println(out.resolve("advice.md"));
      return 0;
    } catch (IOException e) {
      System.err.println("Failed to advise " + auditDir + ": " + e.getMessage());
      return 1;
    }
  }
}
