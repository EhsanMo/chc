package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import chc.fixture.FixtureRepoBuilder;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class ValidateCommandTest {

  @Test
  void writesValidationJsonUnderTheDefaultOutputDir() throws Exception {
    Path defaultOut = Path.of(System.getProperty("user.dir")).resolve("chc-validate");
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");

      String output = runValidateCommand(repo.workingDir().toString());

      Path jsonFile = defaultOut.resolve("validation.json");
      assertThat(jsonFile).exists();
      assertThat(output).contains("validation.json");
      assertThat(output).contains("beatsSloc:");

      String json = Files.readString(jsonFile);
      assertThat(json).contains("\"slocBaseline\"");
      assertThat(json).contains("\"calibration\"");
      assertThat(json).contains("\"thresholdSensitivity\"");
    } finally {
      deleteRecursively(defaultOut);
    }
  }

  private void deleteRecursively(Path dir) throws java.io.IOException {
    if (!Files.exists(dir)) {
      return;
    }
    try (var walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Test
  void writesValidationJsonUnderACustomOutputDir() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");
      Path customOut = repo.workingDir().resolve("custom-out");

      int exitCode =
          new CommandLine(new Chc())
              .execute("validate", repo.workingDir().toString(), "--out", customOut.toString());

      assertThat(exitCode).isEqualTo(0);
      assertThat(customOut.resolve("validation.json")).exists();
    }
  }

  @Test
  void rejectsANonDirectoryArgument() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");
      String missing = repo.workingDir().resolve("does-not-exist").toString();

      int exitCode = new CommandLine(new Chc()).execute("validate", missing);

      assertThat(exitCode).isEqualTo(1);
    }
  }

  private String runValidateCommand(String path) {
    PrintStream originalOut = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      new CommandLine(new Chc()).execute("validate", path);
    } finally {
      System.setOut(originalOut);
    }
    return captured.toString(StandardCharsets.UTF_8);
  }
}
