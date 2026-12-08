package chc.validate;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SlocCounterTest {

  private Path root;

  @BeforeEach
  void setUp() throws Exception {
    root = Files.createTempDirectory("sloc-counter-test");
  }

  @AfterEach
  void tearDown() throws Exception {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Test
  void countsCodeLinesWithinATopLevelTypesRangeExcludingBlankAndCommentOnlyLines() throws Exception {
    Path file = root.resolve("pkg/A.java");
    Files.createDirectories(file.getParent());
    String source =
        "package pkg;\n"
            + "\n"
            + "public class A {\n"
            + "\n"
            + "  private int x = 1;\n"
            + "  // comment only\n"
            + "  private int y = 2;\n"
            + "}\n";
    Files.writeString(file, source);

    Map<String, Integer> sloc = new SlocCounter().count(root);

    assertThat(sloc).containsEntry("pkg.A", 4);
  }

  @Test
  void countsEachTopLevelTypeInAFileSeparately() throws Exception {
    Path file = root.resolve("pkg/Two.java");
    Files.createDirectories(file.getParent());
    String source =
        "package pkg;\n"
            + "\n"
            + "class First {\n"
            + "  int a;\n"
            + "}\n"
            + "\n"
            + "class Second {\n"
            + "  int b;\n"
            + "  int c;\n"
            + "}\n";
    Files.writeString(file, source);

    Map<String, Integer> sloc = new SlocCounter().count(root);

    assertThat(sloc).containsEntry("pkg.First", 3);
    assertThat(sloc).containsEntry("pkg.Second", 4);
  }
}
