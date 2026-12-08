package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import chc.fixture.FixtureRepoBuilder;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class AnalyzeCommandTest {

  @Test
  void writesJsonAndHtmlReportsUnderTheDefaultOutputDir() throws Exception {
    // The default output dir is relative to the caller's cwd, not the (read-only) target repo.
    Path defaultOut = Path.of(System.getProperty("user.dir")).resolve("chc-report");
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");

      String output = runAnalyzeCommand(repo.workingDir().toString());

      assertThat(defaultOut.resolve("report.json")).exists();
      assertThat(defaultOut.resolve("report.html")).exists();
      assertThat(output).contains("report.json");
      assertThat(output).contains("report.html");
    } finally {
      deleteRecursively(defaultOut);
    }
  }

  private void deleteRecursively(Path dir) throws java.io.IOException {
    if (!Files.exists(dir)) {
      return;
    }
    try (var walk = Files.walk(dir)) {
      walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Test
  void writesReportsUnderACustomOutputDir() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");
      Path customOut = repo.workingDir().resolve("custom-out");

      int exitCode =
          new CommandLine(new Chc())
              .execute("analyze", repo.workingDir().toString(), "--out", customOut.toString());

      assertThat(exitCode).isEqualTo(0);
      assertThat(customOut.resolve("report.json")).exists();
      assertThat(customOut.resolve("report.html")).exists();
    }
  }

  @Test
  void rejectsANonDirectoryArgument() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");
      String missing = repo.workingDir().resolve("does-not-exist").toString();

      int exitCode = new CommandLine(new Chc()).execute("analyze", missing);

      assertThat(exitCode).isEqualTo(1);
    }
  }

  private String runAnalyzeCommand(String path) {
    PrintStream originalOut = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      new CommandLine(new Chc()).execute("analyze", path);
    } finally {
      System.setOut(originalOut);
    }
    return captured.toString(StandardCharsets.UTF_8);
  }
}
