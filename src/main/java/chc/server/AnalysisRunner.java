package chc.server;

import chc.cli.AuditCommand;
import java.nio.file.Path;
import picocli.CommandLine;

/** Runs one analysis over a source directory, writing its artifacts into {@code outDir}. */
@FunctionalInterface
public interface AnalysisRunner {

  /** The real pipeline: the existing {@code chc audit} command, run in-process. */
  AnalysisRunner AUDIT =
      (source, outDir) ->
          new CommandLine(new AuditCommand()).execute(source.toString(), "-o", outDir.toString());

  /** Returns the exit code: 0 means success, anything else means the job failed. */
  int run(Path source, Path outDir) throws Exception;
}
