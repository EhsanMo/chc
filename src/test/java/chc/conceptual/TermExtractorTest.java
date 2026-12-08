package chc.conceptual;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TermExtractorTest {

  @Test
  void splitsCamelCaseIntoLowercaseTokens() {
    var tokens = TermExtractor.splitCamelCase("findUserName");
    assertThat(tokens).containsExactlyInAnyOrder("find", "user", "name");
  }

  @Test
  void splitsSnakeCaseIntoLowercaseTokens() {
    var tokens = TermExtractor.splitCamelCase("find_user_name");
    assertThat(tokens).containsExactlyInAnyOrder("find", "user", "name");
  }

  @Test
  void filtersStopwords() {
    var tokens = TermExtractor.splitCamelCase("getUser");
    assertThat(tokens).contains("user");
    assertThat(tokens).doesNotContain("get");
  }

  @Test
  void filtersShortTokens() {
    var tokens = TermExtractor.splitCamelCase("a");
    assertThat(tokens).isEmpty();
  }

  @Test
  void handlesAcronyms() {
    var tokens = TermExtractor.splitCamelCase("XMLParser");
    assertThat(tokens).containsExactlyInAnyOrder("xml", "parser");
  }

  @Test
  void extractsWordsFromText() {
    var tokens = TermExtractor.extractWords("This is a test comment");
    assertThat(tokens).containsExactlyInAnyOrder("test", "comment");
  }

  @Test
  void stripsJavadocHtmlTags() {
    var tokens = TermExtractor.extractWords("This <b>bold</b> text");
    assertThat(tokens).containsExactlyInAnyOrder("bold", "text");
  }

  @Test
  void extractFromFileParsesJavaSource(@TempDir Path tempDir) throws Exception {
    Path file = tempDir.resolve("Test.java");
    java.nio.file.Files.writeString(file, """
        package pkg;
        /** A user service for managing accounts. */
        public class UserService {
          private AccountRepository repository;
          public void findUser(String name) {}
        }
        """);

    var result = TermExtractor.extractFromFile(file);
    assertThat(result).containsKey("pkg.UserService");
    Map<String, Integer> terms = result.get("pkg.UserService");
    assertThat(terms).containsKey("user");
    assertThat(terms).containsKey("service");
    assertThat(terms).containsKey("account");
    assertThat(terms).containsKey("repository");
    assertThat(terms).containsKey("find");
  }

  @Test
  void extractAllWalksProjectTree(@TempDir Path tempDir) throws Exception {
    Path src = tempDir.resolve("src/main/java/pkg");
    java.nio.file.Files.createDirectories(src);
    java.nio.file.Files.writeString(src.resolve("A.java"), """
        package pkg;
        public class Alpha { public void compute() {} }
        """);
    java.nio.file.Files.writeString(src.resolve("B.java"), """
        package pkg;
        public class Beta { public void process() {} }
        """);

    var result = TermExtractor.extractAll(tempDir);
    assertThat(result).containsKey("pkg.Alpha");
    assertThat(result).containsKey("pkg.Beta");
  }

  /**
   * The graph build already holds every file's {@code CompilationUnit}; feeding those in must
   * give exactly what re-reading and re-parsing the files from disk gives (same FQNs, same
   * counts), or CoCC would drift between the two code paths.
   */
  @Test
  void extractAllFromUnitsMatchesExtractAllFromDisk(@TempDir Path tempDir) throws Exception {
    Path src = tempDir.resolve("src/main/java/pkg");
    java.nio.file.Files.createDirectories(src);
    String a = """
        package pkg;
        /** Alpha computes things. */
        public class Alpha {
          enum Mode { FAST, SLOW }
          record Point(int x, int y) {}
          public void computeValue() { int localCounter = 0; }
        }
        """;
    String b = """
        package pkg;
        // Beta processes items.
        public class Beta { public void processItem() {} }
        """;
    java.nio.file.Files.writeString(src.resolve("A.java"), a);
    java.nio.file.Files.writeString(src.resolve("B.java"), b);

    var fromDisk = TermExtractor.extractAll(tempDir);
    JavaParser parser =
        new JavaParser(
            new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17));
    var fromUnits =
        TermExtractor.extractAll(
            List.of(
                parser.parse(a).getResult().orElseThrow(), parser.parse(b).getResult().orElseThrow()));

    // Disk order is Files.walk's (filesystem-dependent); the builder passes units in that same
    // walk order, so only content equality is asserted here.
    assertThat(fromUnits).containsExactlyInAnyOrderEntriesOf(fromDisk);
    assertThat(fromUnits.get("pkg.Alpha")).containsKeys("alpha", "compute", "value", "local", "counter");
  }
}
