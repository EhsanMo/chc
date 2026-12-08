package chc.cli;

import com.github.javaparser.ParseProblemException;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.TypeDeclaration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/**
 * Smoke-test subcommand: walks every {@code
 * .java} file under a directory and counts type declarations (classes,
 * interfaces, enums, records — top-level and nested alike).
 *
 * <p>The real structural graph is built by {@code chc
 * graph}); this command only proves the parser and CLI wiring work end to
 * end.
 */
@Command(
    name = "classes",
    description = "Count Java type declarations under a directory.")
public final class ClassesCommand implements Callable<Integer> {

  @Parameters(index = "0", description = "Path to a directory containing Java source.")
  private Path root;

  private static final String GIT_DIR_SEGMENT =
      java.io.File.separator + ".git" + java.io.File.separator;

  @Override
  public Integer call() throws IOException {
    if (!Files.isDirectory(root)) {
      System.err.println("Not a directory: " + root);
      return 1;
    }

    int count = 0;
    try (Stream<Path> walk = Files.walk(root)) {
      List<Path> javaFiles =
          walk.filter(p -> !p.toString().contains(GIT_DIR_SEGMENT))
              .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
              .filter(p -> p.toString().endsWith(".java"))
              .toList();

      for (Path file : javaFiles) {
        count += countTypesIn(file);
      }
    }

    System.out.println("Classes: " + count);
    return 0;
  }

  private int countTypesIn(Path file) {
    try {
      CompilationUnit cu = StaticJavaParser.parse(file);
      List<TypeDeclaration> types = cu.findAll(TypeDeclaration.class);
      return types.size();
    } catch (ParseProblemException | IOException e) {
      System.err.println("Skipping unparsable file " + file + ": " + e.getMessage());
      return 0;
    }
  }
}
