package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class ChangesCommandTest {

  @TempDir Path tmp;

  /** Runs the command with stdout captured; returns {exitCode, stdout}. */
  private static Object[] changes(Path root, String rev) {
    PrintStream original = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      int exit = new CommandLine(new ChangesCommand()).execute(root.toString(), rev);
      return new Object[] {exit, captured.toString(StandardCharsets.UTF_8)};
    } finally {
      System.setOut(original);
    }
  }

  @Test
  void headShortShaAndFullShaDecomposeTheSameCommand() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("first");
      repo.writeFile("pkg/A.java", "package pkg; class A { void run() {} }").commit("second");
      String full = repo.git().getRepository().resolve("HEAD").name();

      Object[] byHead = changes(repo.workingDir(), "HEAD");
      Object[] byShort = changes(repo.workingDir(), full.substring(0, 10));
      Object[] byFull = changes(repo.workingDir(), full);

      assertThat(byHead[0]).isEqualTo(0);
      assertThat(byShort[0]).isEqualTo(0);
      assertThat(byFull[0]).isEqualTo(0);
      assertThat(byHead[1]).isNotEqualTo("");
      assertThat(byShort[1]).isEqualTo(byFull[1]);
      assertThat(byHead[1]).isEqualTo(byFull[1]);
    }
  }

  @Test
  void unknownRevisionIsRefused() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("first");
      Object[] result = changes(repo.workingDir(), "deadbeefdeadbeef");
      assertThat(result[0]).isEqualTo(1);
    }
  }

  @Test
  void directoryThatIsNotARepositoryIsRefusedWithAClearError() throws Exception {
    Path plain = Files.createDirectories(tmp.resolve("plain"));
    PrintStream original = System.err;
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
    try {
      int exit = new CommandLine(new ChangesCommand()).execute(plain.toString(), "HEAD");
      assertThat(exit).isEqualTo(1);
    } finally {
      System.setErr(original);
    }
    assertThat(err.toString(StandardCharsets.UTF_8)).contains("Not a git repository: " + plain);
  }
}
