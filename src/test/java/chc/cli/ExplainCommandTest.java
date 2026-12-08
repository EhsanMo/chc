package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import chc.fixture.FixtureRepoBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class ExplainCommandTest {

  private static final Instant SEED = Instant.parse("2020-01-01T00:00:00Z");
  private static final Instant LATER = Instant.parse("2021-06-01T00:00:00Z");

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void emitsOneRowPerServerCommitWithTheFixedColumnSet() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", "package pkg;\npublic class Server {}\n")
          .commit("drop oldName", LATER);
      repo.writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  public int use() { return 0; }\n}\n")
          .commit("stop calling oldName", LATER.plusSeconds(86_400));

      JsonNode json = mapper.readTree(run(repo.workingDir().toString()));

      assertThat(json.get("client").asText()).isEqualTo("pkg.Client");
      assertThat(json.get("server").asText()).isEqualTo("pkg.Server");
      assertThat(json.get("totals").get("nameChangeUnits").asInt()).isEqualTo(1);
      assertThat(json.get("totals").get("touched14d").asInt()).isEqualTo(1);

      JsonNode row = json.get("rows").get(0);
      assertThat(row.get("author").asText()).contains("Fixture Author");
      assertThat(row.get("classifierVerdict").asText()).isIn("EXPOSING", "HIDDEN");
      assertThat(row.has("baseRate14d")).isTrue();
      assertThat(row.has("formationPeriod")).isTrue();
      assertThat(row.has("beforeEdgeBirth")).isTrue();

      JsonNode unit = row.get("units").get(0);
      assertThat(unit.get("member").asText()).isEqualTo("oldName");
      assertThat(unit.get("reach").get("atParent").asBoolean()).isTrue();
      // 0 d, 14 d, and the post-hoc latest-prior sensitivity window.
      assertThat(unit.get("outcomes")).hasSize(3);
      assertThat(unit.get("outcomes").get(2).get("window").asText()).isEqualTo("14d-latestPrior");
      assertThat(row.has("largeCommit")).isTrue();
      // Co-change is deliberately absent: the outcome is whether the diff touched the name.
      assertThat(unit.get("outcomes").toString()).doesNotContain("coChange");
    }
  }

  @Test
  void rejectsAnEdgeTheStructuralGraphDoesNotHave() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      int exitCode =
          new CommandLine(new Chc())
              .execute("explain", repo.workingDir().toString(), "pkg.Client", "pkg.Absent");

      assertThat(exitCode).isEqualTo(1);
    }
  }

  @Test
  void rejectsANonDirectoryArgument() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      String missing = repo.workingDir().resolve("does-not-exist").toString();

      int exitCode =
          new CommandLine(new Chc()).execute("explain", missing, "pkg.Client", "pkg.Server");

      assertThat(exitCode).isEqualTo(1);
    }
  }

  private FixtureRepoBuilder seeded() throws Exception {
    FixtureRepoBuilder repo = FixtureRepoBuilder.create();
    repo.writeFile(
            "pkg/Server.java",
            "package pkg;\npublic class Server {\n  public int oldName() { return 1; }\n}\n")
        .writeFile(
            "pkg/Client.java",
            "package pkg;\npublic class Client {\n"
                + "  private final Server server = new Server();\n"
                + "  public int use() { return server.oldName(); }\n}\n")
        .commit("seed", SEED);
    return repo;
  }

  private String run(String path) {
    PrintStream originalOut = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      new CommandLine(new Chc()).execute("explain", path, "pkg.Client", "pkg.Server");
    } finally {
      System.setOut(originalOut);
    }
    return captured.toString(StandardCharsets.UTF_8);
  }
}
