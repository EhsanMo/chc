package chc.structure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Serializes method-level coupling edges as JSONL: one line per {@link MethodSitePair} of each
 * {@link PairMetrics}, shaped {@code {client, server, caller, callee}}. Lines are sorted by
 * (client, server, caller, callee) so the output is deterministic. Only pairs with {@code
 * uses() == true} are meant to be passed in — the caller filters.
 */
public final class MethodEdgeWriter {

  private static final Comparator<Edge> ORDER =
      Comparator.comparing(Edge::client)
          .thenComparing(Edge::server)
          .thenComparing(Edge::caller)
          .thenComparing(Edge::callee);

  private final ObjectMapper mapper = new ObjectMapper();

  public void write(List<PairMetrics> pairs, PrintStream out) throws IOException {
    List<Edge> edges = new ArrayList<>();
    for (PairMetrics pair : pairs) {
      for (MethodSitePair site : pair.methodSitePairs()) {
        edges.add(
            new Edge(
                pair.key().client(),
                pair.key().server(),
                site.callerSignature(),
                site.calleeQualifiedSignature()));
      }
    }
    edges.sort(ORDER);
    for (Edge edge : edges) {
      ObjectNode node = mapper.createObjectNode();
      node.put("client", edge.client());
      node.put("server", edge.server());
      node.put("caller", edge.caller());
      node.put("callee", edge.callee());
      out.println(mapper.writeValueAsString(node));
    }
  }

  /** Writes the edges to {@code path}, creating or overwriting the file as UTF-8. */
  public void write(List<PairMetrics> pairs, Path path) throws IOException {
    try (OutputStream os = Files.newOutputStream(path);
        PrintStream out = new PrintStream(os, false, StandardCharsets.UTF_8)) {
      write(pairs, out);
      if (out.checkError()) {
        throw new IOException("failed writing " + path.getFileName());
      }
    }
  }

  private record Edge(String client, String server, String caller, String callee) {}
}
