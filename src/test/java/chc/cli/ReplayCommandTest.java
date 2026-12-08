package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import chc.fixture.FixtureRepoBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class ReplayCommandTest {

  private static final String DIR = "src/main/java/pkg/";
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final List<String> RANKERS = List.of("support", "confidence", "current", "random");

  @Test
  void postSeedCoChangesAndReferencesCannotAlterRankings() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(DIR + "Server.java", server("int", "0", "int"))
          .writeFile(DIR + "Alpha.java", client("Alpha", "server.process(1)", "0"))
          .writeFile(DIR + "Zulu.java", client("Zulu", "server.process(1)", "0"))
          .writeFile(DIR + "ConstructorOnly.java",
              """
              package pkg;
              class ConstructorOnly {
                Object create() { return new Server(); }
              }
              """)
          .writeFile(DIR + "Late.java", "package pkg; class Late { int run() { return 0; } }")
          .commit("bootstrap");
      repo.writeFile(DIR + "Server.java", server("int", "0", "long"))
          .commit("earlier API change before the cut");
      repo.writeFile(DIR + "Server.java", server("int", "1", "long"))
          .writeFile(DIR + "Alpha.java", client("Alpha", "server.process(1)", "1"))
          .commit("past co-change of Alpha and Server");
      Instant seedTime = Instant.parse("2020-01-01T00:00:06Z");
      repo.writeFile(DIR + "Server.java", server("int", "2", "long"))
          .writeFile(DIR + "Zulu.java", client("Zulu", "server.process(1)", "1"))
          .commit("same-second co-change excluded by the temporal boundary", seedTime);
      String seedSha = repo.writeFile(DIR + "Server.java", server("long", "2", "double"))
          .writeFile(DIR + "Alpha.java", client("Alpha", "server.process(1L)", "1"))
          .commit("change two signatures and adapt Alpha", seedTime).name();

      JsonNode before = replay(repo, "before", "0.5", "4");
      JsonNode first = before.path("seeds").get(0);
      assertThat(first.path("sha").asText()).isEqualTo(seedSha);
      assertThat(first.path("seed").path("member").asText()).isEqualTo("process");
      assertThat(first.path("seed").path("before").asText()).isEqualTo("public int process(int)");
      assertThat(first.path("seed").path("after").asText()).isEqualTo("public int process(long)");
      assertThat(first.path("candidateCount").asInt()).isEqualTo(3);
      assertThat(first.path("rankings").path("support").get(0).path("candidate").asText())
          .isEqualTo("pkg.Alpha");
      assertThat(first.path("rankings").path("support").get(0).path("score").asInt())
          .isEqualTo(2);
      assertThat(first.path("rankings").path("support").get(2).path("score").asInt())
          .isEqualTo(1);
      assertThat(first.path("verifiedFollowUps").path("pkg.Alpha").path("line").asText())
          .contains("server.process(1L)");
      assertThat(first.path("verifiedFollowUps").path("pkg.Alpha").path("sha").asText())
          .isEqualTo(seedSha);
      assertThat(before.path("summary").path("hitsPer10").path("support").asDouble())
          .isEqualTo(2.5);

      String followUpSha = repo.writeFile(DIR + "Server.java", server("long", "3", "double"))
          .writeFile(DIR + "Zulu.java", client("Zulu", "server.process(1L)", "1"))
          .writeFile(DIR + "Late.java", client("Late", "server.process(1L)", "0"))
          .commit("adapt Zulu and add a new caller").name();
      repo.writeFile(DIR + "Server.java", server("long", "4", "double"))
          .writeFile(DIR + "Zulu.java", client("Zulu", "server.process(1L)", "2"))
          .commit("second Zulu and Server co-change");
      repo.writeFile(DIR + "ConstructorOnly.java", """
          package pkg;
          class ConstructorOnly {
            Object create() { return new Server(); } // process is only mentioned in a comment
          }
          """).commit("comment with the seed name beside an unchanged line");
      repo.writeFile(DIR + "ConstructorOnly.java", """
          package pkg;
          class ConstructorOnly {
            Object create() { return new Server().process(1L); }
          }
          """).commit("touch the changed member as a different author",
          seedTime.plusSeconds(7), "Other Author", "other@chc.test");

      JsonNode after = replay(repo, "after", "0.5", "4");
      JsonNode again = after.path("seeds").get(0);
      assertThat(again.path("sha").asText()).isEqualTo(seedSha);
      assertThat(again.path("candidateCount").asInt()).isEqualTo(3);
      for (String ranker : RANKERS) {
        JsonNode original = first.path("rankings").path(ranker);
        JsonNode repeated = again.path("rankings").path(ranker);
        assertThat(names(repeated)).isEqualTo(names(original));
        assertThat(names(repeated)).containsExactlyInAnyOrder(
            "pkg.Alpha", "pkg.ConstructorOnly", "pkg.Zulu");
        for (int i = 0; i < original.size(); i++) {
          assertThat(repeated.get(i).path("score")).isEqualTo(original.get(i).path("score"));
        }
      }
      assertThat(again.path("verifiedFollowUps").path("pkg.Zulu").path("sha").asText())
          .isEqualTo(followUpSha);
      assertThat(again.path("verifiedFollowUps").path("pkg.Zulu").path("line").asText())
          .contains("server.process(1L)");
      assertThat(again.path("verifiedFollowUps").has("pkg.ConstructorOnly")).isFalse();
      assertThat(after.path("summary").path("hitsPer10").path("support").asDouble())
          .isEqualTo(5.0);
      assertThat(after.path("summary").path("deltaCi95").path("lower").asDouble()).isZero();
    }
  }

  @Test
  void recordsAFieldVisibilitySeedWithNoReviewSlots() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(DIR + "Server.java", "package pkg; class Server { public int value = 1; }")
          .commit("bootstrap");
      repo.writeFile(DIR + "Server.java", "package pkg; class Server { protected long value = 2; }")
          .commit("change the field visibility, type and initializer");

      JsonNode result = replay(repo, "empty", "0.5", "3");
      JsonNode summary = result.path("summary");
      assertThat(summary.path("seeds").asInt()).isEqualTo(1);
      assertThat(summary.path("evaluatedSeeds").asInt()).isZero();
      assertThat(summary.path("zeroCandidateSeeds").asInt()).isEqualTo(1);
      assertThat(summary.path("deltaCi95").isNull()).isTrue();
      JsonNode edit = result.path("seeds").get(0).path("seed");
      assertThat(edit.path("before").asText()).isEqualTo("public int value");
      assertThat(edit.path("after").asText()).isEqualTo("protected long value");
    }
  }

  private static JsonNode replay(FixtureRepoBuilder repo, String run, String cut, String k)
      throws Exception {
    Path out = Files.createTempDirectory(repo.workingDir(), run);
    int exit = new CommandLine(new Chc()).execute("replay", repo.workingDir().toString(),
        "-o", out.toString(), "--max-seeds", "1", "--cut", cut, "--k", k);
    assertThat(exit).isZero();
    assertThat(out.resolve("replay-summary.tsv")).exists();
    assertThat(out.resolve("replay.md")).exists();
    return JSON.readTree(out.resolve("replay.json").toFile());
  }

  private static List<String> names(JsonNode ranking) {
    return StreamSupport.stream(ranking.spliterator(), false)
        .map(entry -> entry.path("candidate").asText())
        .toList();
  }

  private static String server(String parameter, String constant, String otherParameter) {
    return """
        package pkg;
        public class Server {
          public int process(%s value) { return %s; }
          public void other(%s value) {}
        }
        """.formatted(parameter, constant, otherParameter);
  }

  private static String client(String name, String call, String constant) {
    return """
        package pkg;
        class %s {
          Server server;
          int run() { return %s + %s; }
        }
        """.formatted(name, call, constant);
  }
}
