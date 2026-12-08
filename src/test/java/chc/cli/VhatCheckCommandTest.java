package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class VhatCheckCommandTest {

  @Test
  void passesResultsAsTheLastArgument(@TempDir Path dir) {
    Path script = dir.resolve("vhat_holdout_check.py");
    Path results = dir.resolve("study results");
    VhatCheckCommand cmd = new VhatCheckCommand();
    new CommandLine(cmd).parseArgs(results.toString(), "--python", "python3.10");

    assertThat(cmd.buildCommand(script))
        .containsExactly("python3.10", script.toString(), results.toString());
  }

  @Test
  void rejectsAMissingResultsDirectoryWithAUsageError(@TempDir Path dir) {
    int code = new CommandLine(new Chc())
        .execute("vhat-check", "--script", dir.resolve("vhat_holdout_check.py").toString());

    assertThat(code).isEqualTo(2);
  }

  @Test
  void runsTheScriptWithTheResultsDirectory(@TempDir Path dir) throws Exception {
    Path script = dir.resolve("fake.py");
    Path results = Files.createDirectory(dir.resolve("study results"));
    Files.writeString(script, """
        import sys
        from pathlib import Path

        script, results = sys.argv
        (Path(results) / 'output.txt').write_text('ok')
        """);

    int code = new CommandLine(new Chc())
        .execute("vhat-check", "--script", script.toString(), results.toString());

    assertThat(code).isZero();
    assertThat(Files.readString(results.resolve("output.txt"))).isEqualTo("ok");
  }

  @Test
  void returnsTheScriptsNonzeroExitCode(@TempDir Path dir) throws Exception {
    Path script = dir.resolve("fake.py");
    Files.writeString(script, "raise SystemExit(7)\n");

    int code = new CommandLine(new Chc())
        .execute("vhat-check", "--script", script.toString(), dir.toString());

    assertThat(code).isEqualTo(7);
  }

  @Test
  void failsWhenTheExplicitScriptIsMissing(@TempDir Path dir) {
    int code = new CommandLine(new Chc())
        .execute("vhat-check", "--script", dir.resolve("nope.py").toString(), dir.toString());

    assertThat(code).isEqualTo(1);
  }
}
