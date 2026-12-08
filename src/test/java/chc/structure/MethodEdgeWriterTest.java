package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MethodEdgeWriterTest {

  private static PairMetrics pair(String client, String server, MethodSitePair... sites) {
    PairMetrics pm = new PairMetrics(new PairKey(client, server));
    for (MethodSitePair site : sites) {
      pm.recordMethodSitePair(site);
    }
    return pm;
  }

  private static List<String> render(List<PairMetrics> pairs) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
      new MethodEdgeWriter().write(pairs, out);
    }
    return bytes.toString(StandardCharsets.UTF_8).lines().toList();
  }

  @Test
  void emitsOneSortedLinePerMethodSitePair() throws IOException {
    // Inserted out of order on purpose: the writer must sort by (client, server, caller, callee).
    PairMetrics clientToServer =
        pair(
            "pkg.Client",
            "pkg.Server",
            new MethodSitePair("pkg.Client#run()", "pkg.Server#stop()"),
            new MethodSitePair("pkg.Client#a()", "pkg.Server#x()"));
    PairMetrics otherClient =
        pair(
            "pkg.Alpha",
            "pkg.Server",
            new MethodSitePair("pkg.Alpha#go()", "pkg.Server#x()"));

    assertThat(render(List.of(clientToServer, otherClient)))
        .containsExactly(
            "{\"client\":\"pkg.Alpha\",\"server\":\"pkg.Server\",\"caller\":\"pkg.Alpha#go()\","
                + "\"callee\":\"pkg.Server#x()\"}",
            "{\"client\":\"pkg.Client\",\"server\":\"pkg.Server\",\"caller\":\"pkg.Client#a()\","
                + "\"callee\":\"pkg.Server#x()\"}",
            "{\"client\":\"pkg.Client\",\"server\":\"pkg.Server\",\"caller\":\"pkg.Client#run()\","
                + "\"callee\":\"pkg.Server#stop()\"}");
  }

  @Test
  void writesFileAsUtf8ReplacingPreviousContent(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("methods.jsonl");
    Files.writeString(file, "stale\n", StandardCharsets.UTF_8);

    new MethodEdgeWriter()
        .write(
            List.of(
                pair(
                    "pkg.Client",
                    "pkg.Server",
                    new MethodSitePair("pkg.Client#a()", "pkg.Server#x()"))),
            file);

    assertThat(Files.readString(file, StandardCharsets.UTF_8))
        .isEqualTo(
            "{\"client\":\"pkg.Client\",\"server\":\"pkg.Server\",\"caller\":\"pkg.Client#a()\","
                + "\"callee\":\"pkg.Server#x()\"}\n");
  }
}
