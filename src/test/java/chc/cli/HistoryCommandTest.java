package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import chc.fixture.FixtureRepoBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class HistoryCommandTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void emitsATransactionSummaryWithFilterDropCounts() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");
      repo.writeFile("pkg/A.java", "package pkg; class A { void m() {} }").commit("modify A");
      repo.writeFile("pkg/B.java", "package pkg; class B {}").commit("Auto-generated update");

      String output = runHistoryCommand(repo.workingDir().toString());
      JsonNode json = mapper.readTree(output);

      assertThat(json.get("totalTransactions").asInt()).isEqualTo(3);
      assertThat(json.get("dropCounts").get("merge-commit").asInt()).isZero();
      assertThat(json.get("dropCounts").get("large-entity-count-30-rose").asInt()).isZero();
      // FixtureRepoBuilder's commits are all seconds apart, so every commit here necessarily
      // falls within the anchor's first year — FirstYearFilter drops all 3 before the
      // generated-message filter ever sees them. That specific interaction (survivors, per-
      // keyword drops) is covered against synthetic timestamps in FilterStackTest instead; this
      // test only proves the CLI wiring (extractor -> filter stack -> JSON) is correct.
      assertThat(json.get("dropCounts").get("first-year-hassan").asInt()).isEqualTo(3);
      assertThat(json.get("survivingTransactions").asInt()).isZero();
      assertThat(json.get("innerClassEntitiesExcluded").asLong()).isZero();
    }
  }

  @Test
  void rejectsANonDirectoryArgument() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");
      String missing = repo.workingDir().resolve("does-not-exist").toString();

      int exitCode = new CommandLine(new Chc()).execute("history", missing);

      assertThat(exitCode).isEqualTo(1);
    }
  }

  private String runHistoryCommand(String path) {
    PrintStream originalOut = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      new CommandLine(new Chc()).execute("history", path);
    } finally {
      System.setOut(originalOut);
    }
    return captured.toString(StandardCharsets.UTF_8);
  }
}
