package chc.server;

import chc.advice.AdviceWriter;
import chc.cli.AuditCommand;
import java.io.IOException;
import java.nio.file.Path;
import picocli.CommandLine;

/** Runs one analysis over a source directory, writing its artifacts into {@code outDir}. */
@FunctionalInterface
public interface AnalysisRunner {

  /**
   * The real pipeline: the existing {@code chc audit} command, run in-process, then advice written
   * next to its output. Advice is best effort: a failure is logged and does not fail the job.
   */
  AnalysisRunner AUDIT =
      (source, outDir) -> {
        int exitCode =
            new CommandLine(new AuditCommand()).execute(source.toString(), "-o", outDir.toString());
        if (exitCode == 0) {
          try {
            AdviceWriter.writeAtomically(outDir);
          } catch (IOException | RuntimeException e) {
            System.err.println("advice not written for " + outDir + ": " + e);
          }
        }
        return exitCode;
      };

  /** Returns the exit code: 0 means success, anything else means the job failed. */
  int run(Path source, Path outDir) throws Exception;
}
