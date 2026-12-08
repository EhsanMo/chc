package chc.cli;

import chc.structure.GraphJsonWriter;
import chc.structure.MethodEdgeWriter;
import chc.structure.PairMetrics;
import chc.structure.StructuralGraphBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * Emits the structural coupling graph ({@code uses}, used-API surface, implementation-access
 * implementation-access ratio, structural components) for every ordered (client, server) pair with
 * resolved usage, as JSONL to stdout.
 */
@Command(
    name = "graph",
    description = "Emit the structural coupling graph for a Java repo as JSONL.")
public final class GraphCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a directory containing Java source.")
  private Path root;

  @Option(
      names = "--methods",
      description =
          "Emit method-level edges (client, server, caller, callee) instead of class-pair metrics.")
  private boolean methods;

  @Override
  public Integer call() throws IOException {
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }

    List<PairMetrics> pairs = new StructuralGraphBuilder().build(root);
    List<PairMetrics> used = pairs.stream().filter(PairMetrics::uses).toList();
    if (methods) {
      new MethodEdgeWriter().write(used, System.out);
    } else {
      new GraphJsonWriter().write(used, System.out);
    }
    return 0;
  }
}
