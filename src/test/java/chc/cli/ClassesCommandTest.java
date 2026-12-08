package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import chc.fixture.FixtureRepoBuilder;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class ClassesCommandTest {

  @Test
  void countsTopLevelAndNestedTypesAcrossFiles() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/a/A.java",
              "package a;\n"
                  + "class A {\n"
                  + "  static class Inner {}\n"
                  + "}\n")
          .commit("add A with a nested class");
      repo.writeFile("src/main/java/a/B.java", "package a;\ninterface B {}\n")
          .commit("add B");

      String output = runClassesCommand(repo.workingDir().toString());

      assertThat(output).contains("Classes: 3");
    }
  }

  @Test
  void rejectsANonDirectoryArgument() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/a/A.java", "package a;\nclass A {}\n").commit("add A");
      String missing = repo.workingDir().resolve("does-not-exist").toString();

      int exitCode = new CommandLine(new Chc()).execute("classes", missing);

      assertThat(exitCode).isEqualTo(1);
    }
  }

  /** ClassesCommand writes to System.out directly, so capture it there rather than picocli's out. */
  private String runClassesCommand(String path) {
    PrintStream originalOut = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      new CommandLine(new Chc()).execute("classes", path);
    } finally {
      System.setOut(originalOut);
    }
    return captured.toString(StandardCharsets.UTF_8);
  }
}
