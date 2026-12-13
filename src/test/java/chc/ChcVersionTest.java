package chc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class ChcVersionTest {

  @Test
  void versionFlagPrintsOneChcLine() {
    StringWriter out = new StringWriter();
    CommandLine cl = new CommandLine(new Chc());
    cl.setOut(new PrintWriter(out));
    assertEquals(0, cl.execute("--version"));
    String text = out.toString().trim();
    assertTrue(text.startsWith("chc "), text);
    assertEquals(1, text.lines().count(), text);
  }
}
