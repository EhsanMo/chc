package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class IdcReleaseCommandTest {

  @Test
  void passesTagsAndFlagsToTheScriptInOrder(@TempDir Path dir) throws Exception {
    IdcReleaseCommand cmd = new IdcReleaseCommand();
    new CommandLine(cmd)
        .parseArgs("--repo", "/r", "--tags", "v1,v2,v3", "--out", "/o.csv", "--main-only", "--name", "x");
    List<String> built = cmd.buildCommand(dir.resolve("idc_release.py"));
    assertThat(built.subList(2, built.size()))
        .containsExactly("--repo", "/r", "--out", "/o.csv", "--tags", "v1", "v2", "v3", "--main-only", "--name", "x");
  }

  @Test
  void studyConfigIsPassedOnlyWhenRequested(@TempDir Path dir) {
    IdcReleaseCommand explicit = new IdcReleaseCommand();
    new CommandLine(explicit).parseArgs("--repo", "/r", "--tags", "v1,v2", "--out", "/o.csv", "--study-config", "netty");
    assertThat(explicit.buildCommand(dir.resolve("idc_release.py"))).containsSequence("--study-config", "netty");

    IdcReleaseCommand plain = new IdcReleaseCommand();
    new CommandLine(plain).parseArgs("--repo", "/netty", "--tags", "v1,v2", "--out", "/o.csv");
    assertThat(plain.buildCommand(dir.resolve("idc_release.py"))).doesNotContain("--study-config");
  }

  @Test
  void runsTheScriptAndReturnsItsExitCode(@TempDir Path dir) throws Exception {
    Path script = dir.resolve("fake.py");
    Files.writeString(script, "import sys\nopen(sys.argv[sys.argv.index('--out')+1],'w').write('ok')\n");
    Path out = dir.resolve("o.csv");
    int code =
        new CommandLine(new Chc())
            .execute("idc-release", "--repo", dir.toString(), "--tags", "a,b", "--out", out.toString(),
                "--script", script.toString());
    assertThat(code).isZero();
    assertThat(Files.readString(out)).isEqualTo("ok");
  }

  @Test
  void failsWhenTheScriptIsMissing(@TempDir Path dir) {
    int code =
        new CommandLine(new Chc())
            .execute("idc-release", "--repo", dir.toString(), "--tags", "a,b", "--out", dir.resolve("o").toString(),
                "--script", dir.resolve("nope.py").toString());
    assertThat(code).isEqualTo(1);
  }
}
