package chc.validate;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.Range;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.TypeDeclaration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * SLOC baseline: non-blank, non-comment-only source lines within each
 * top-level type's own {@link Range}, keyed by FQN. Package declarations, imports, and
 * blank/trailing lines outside the type's range are not counted.
 */
public final class SlocCounter {

  private static final String GIT_DIR_SEGMENT =
      java.io.File.separator + ".git" + java.io.File.separator;

  public Map<String, Integer> count(Path projectRoot) throws IOException {
    JavaParser parser = new JavaParser();
    Map<String, Integer> sloc = new LinkedHashMap<>();
    for (Path file : javaFilesUnder(projectRoot)) {
      parseQuietly(parser, file).ifPresent(cu -> countTypesIn(cu, file, sloc));
    }
    return sloc;
  }

  private void countTypesIn(CompilationUnit cu, Path file, Map<String, Integer> sloc) {
    List<String> lines;
    try {
      lines = Files.readAllLines(file);
    } catch (IOException e) {
      return;
    }
    String packageName = cu.getPackageDeclaration().map(pd -> pd.getNameAsString()).orElse("");
    for (TypeDeclaration<?> type : cu.getTypes()) {
      type.getRange()
          .ifPresent(
              range -> {
                String fqn =
                    packageName.isEmpty()
                        ? type.getNameAsString()
                        : packageName + "." + type.getNameAsString();
                sloc.put(fqn, countSloc(lines, range));
              });
    }
  }

  private int countSloc(List<String> lines, Range range) {
    int count = 0;
    for (int lineNo = range.begin.line; lineNo <= range.end.line; lineNo++) {
      String line = lines.get(lineNo - 1).trim();
      if (line.isEmpty()) {
        continue;
      }
      if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*") || line.equals("*/")) {
        continue;
      }
      count++;
    }
    return count;
  }

  private List<Path> javaFilesUnder(Path root) throws IOException {
    try (Stream<Path> walk = Files.walk(root)) {
      return walk.filter(p -> !p.toString().contains(GIT_DIR_SEGMENT))
          .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .filter(p -> p.toString().endsWith(".java"))
          .toList();
    }
  }

  private Optional<CompilationUnit> parseQuietly(JavaParser parser, Path file) {
    try {
      ParseResult<CompilationUnit> result = parser.parse(file);
      if (!result.isSuccessful() || result.getResult().isEmpty()) {
        return Optional.empty();
      }
      return result.getResult();
    } catch (IOException e) {
      return Optional.empty();
    }
  }
}
