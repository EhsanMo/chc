package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import chc.fixture.FixtureRepoBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class AuditCommandTest {

  @Test
  void emitsAHoldoutScorecardBesideTheInSampleOne() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server;
                public void run() { server.process(); }
              }
              """)
          .commit("bootstrap", bootstrap);
      repo.writeFile(
              "src/main/java/pkg/LateClient.java",
              """
              package pkg;
              public class LateClient {
                private Server server;
                public void run() { server.process(); }
              }
              """)
          .commit("add late client", bootstrap.plus(Duration.ofDays(400)));
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void shutdown() {}
              }
              """)
          .commit("add shutdown()", bootstrap.plus(Duration.ofDays(401)));
      Path out = repo.workingDir().resolve("out");

      int exitCode =
          new CommandLine(new Chc())
              .execute("audit", repo.workingDir().toString(), "--out", out.toString(),
                  "--holdout-cut", "0.5");

      assertThat(exitCode).isEqualTo(0);
      JsonNode root = new ObjectMapper().readTree(out.resolve("audit.json").toFile());
      assertThat(root.get("scorecard").size()).isGreaterThan(0);
      assertThat(root.get("scorecardHoldout").size()).isEqualTo(root.get("scorecard").size());
      JsonNode holdout = root.get("holdout");
      assertThat(holdout.get("cut").asDouble()).isEqualTo(0.5);
      assertThat(holdout.get("trainTransactions").asInt()).isEqualTo(1);
      assertThat(holdout.get("testTransactions").asInt()).isEqualTo(2);
      assertThat(holdout.get("cutTime").asText()).startsWith("2021-02-04");

      JsonNode calibrationCard = root.get("calibrationCard");
      assertThat(calibrationCard).isNotNull();
      assertThat(calibrationCard.get("candidates")).hasSize(3);
      assertThat(calibrationCard.get("status")).isNotNull();

      assertThat(java.nio.file.Files.exists(out.resolve("ranking.json"))).isTrue();
      assertThat(java.nio.file.Files.exists(out.resolve("graph.jsonl"))).isTrue();
      assertThat(java.nio.file.Files.exists(out.resolve("methods.jsonl"))).isTrue();
      assertThat(root.get("hotspotDigest").isArray()).isTrue();
      JsonNode rankingRoot = new ObjectMapper().readTree(out.resolve("ranking.json").toFile());
      assertThat(rankingRoot.get("status")).isNotNull();

      Path outAtCut = repo.workingDir().resolve("out-at-cut");
      int exitCodeAtCut =
          new CommandLine(new Chc())
              .execute("audit", repo.workingDir().toString(), "--out", outAtCut.toString(),
                  "--holdout-cut", "0.5", "--structure-at-cut");

      assertThat(exitCodeAtCut).isEqualTo(0);
      JsonNode atCut = new ObjectMapper().readTree(outAtCut.resolve("audit.json").toFile());
      assertThat(atCut.get("holdout")).isEqualTo(holdout);
      assertThat(atCut.get("scorecard")).isEqualTo(root.get("scorecard"));
      assertThat(root.get("scorecardHoldout").get(0).get("n").asInt()).isEqualTo(2);
      assertThat(atCut.get("scorecardHoldout").get(0).get("n").asInt()).isEqualTo(1);
    }
  }

  @Test
  void defaultRunFitsAlphaAndReportsTheSourceHonestly() throws Exception {
    // A two-commit fixture never has an entity with n_d >= 2 (the volatility fit needs at
    // least two such entities), so the fit is degenerate and must fall back to DEFAULT_ALPHA,
    // reported as "default" rather than fabricating "fitted".
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
              }
              """)
          .commit("bootstrap");
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void shutdown() {}
              }
              """)
          .commit("add shutdown()");
      Path out = repo.workingDir().resolve("out");

      int exitCode =
          new CommandLine(new Chc())
              .execute("audit", repo.workingDir().toString(), "--out", out.toString());

      assertThat(exitCode).isEqualTo(0);
      JsonNode idcPrior =
          new ObjectMapper().readTree(out.resolve("audit.json").toFile()).get("idcPrior");
      assertThat(idcPrior.get("alphaSource").asText()).isEqualTo("default");
      assertThat(idcPrior.get("alpha").asDouble()).isEqualTo(10.0);
    }
  }

  @Test
  void idcAlphaOptionOverridesFittingOnBothScorecards() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/Server.java", "package pkg; public class Server {}")
          .commit("bootstrap");
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              "package pkg; public class Server { public void a() {} }")
          .commit("add a()");
      Path out = repo.workingDir().resolve("out");

      int exitCode =
          new CommandLine(new Chc())
              .execute(
                  "audit", repo.workingDir().toString(), "--out", out.toString(), "--idc-alpha",
                  "3.0");

      assertThat(exitCode).isEqualTo(0);
      JsonNode idcPrior =
          new ObjectMapper().readTree(out.resolve("audit.json").toFile()).get("idcPrior");
      assertThat(idcPrior.get("alphaSource").asText()).isEqualTo("override");
      assertThat(idcPrior.get("alpha").asDouble()).isEqualTo(3.0);
    }
  }

  @Test
  void rejectsAHoldoutCutOutsideTheOpenUnitInterval() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");

      int exitCode =
          new CommandLine(new Chc())
              .execute("audit", repo.workingDir().toString(), "--holdout-cut", "1.0");

      assertThat(exitCode).isEqualTo(2); // picocli usage error, raised before any analysis
    }
  }

  @Test
  void invalidHoldoutCutAndIdcAlphaAreUsageErrorsRaisedBeforeAnyWork() {
    // The root does not exist: a usage error (2) proves validation runs before the directory check (1).
    for (String cut : new String[] {"0", "-0.5", "1", "1.5", "NaN"}) {
      int exitCode = new CommandLine(new Chc()).execute("audit", "/no/such/dir", "--holdout-cut", cut);
      assertThat(exitCode).as("--holdout-cut " + cut).isEqualTo(2);
    }
    for (String alpha : new String[] {"0", "-1", "NaN"}) {
      int exitCode = new CommandLine(new Chc()).execute("audit", "/no/such/dir", "--idc-alpha", alpha);
      assertThat(exitCode).as("--idc-alpha " + alpha).isEqualTo(2);
    }
  }

  @Test
  void aMissingDirectoryStillExitsOneWhenTheOptionsAreValid() {
    int exitCode = new CommandLine(new Chc()).execute("audit", "/no/such/dir", "--holdout-cut", "0.5", "--idc-alpha", "2");
    assertThat(exitCode).isEqualTo(1);
  }
}
