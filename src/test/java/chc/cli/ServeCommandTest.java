package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class ServeCommandTest {

  @Test
  void aBlankTokenIsAUsageErrorBeforeTheServerStarts() {
    int code = new CommandLine(new Chc()).execute("serve", "--token", "                ");

    assertThat(code).isEqualTo(2);
  }
}
