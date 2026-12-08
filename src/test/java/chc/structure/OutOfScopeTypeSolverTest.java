package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A scoped analysis (a subdirectory of a module) must still resolve types from the rest of the
 * module's source root — that is what the old directory-backed solver did — but must never ask
 * the directory solver about a name inside a package the scope already parsed in full, since a
 * miss there makes it re-parse the whole package directory.
 */
final class OutOfScopeTypeSolverTest {

  @Test
  void resolvesOutOfScopeSupertypeButNotInScopeMisses(@TempDir Path root) throws Exception {
    Path src = root.resolve("src/main/java");
    Files.createDirectories(src.resolve("mod/conf"));
    Files.createDirectories(src.resolve("mod/fs"));
    Files.writeString(
        src.resolve("mod/conf/Configured.java"),
        "package mod.conf;\npublic class Configured {\n  public int getConf() {\n    return 1;\n  }\n}\n");
    String command =
        "package mod.fs;\nimport mod.conf.Configured;\npublic class Command extends Configured {\n"
            + "  int run() {\n    return getConf();\n  }\n}\n";
    Files.writeString(src.resolve("mod/fs/Command.java"), command);

    ParsedTypeSolver inScope = new ParsedTypeSolver();
    CountingSolver directory = new CountingSolver(new JavaParserTypeSolver(src));
    // Same wiring as the production configuration, with a counting delegate in the fallback.
    OutOfScopeTypeSolver fallback = new OutOfScopeTypeSolver(inScope, List.of(directory));
    ParserConfiguration configuration = TypeSolvers.configurationFor(inScope, fallback);
    JavaParser parser = new JavaParser(configuration);
    CompilationUnit cu = parser.parse(command).getResult().orElseThrow();
    inScope.registerAll(List.of(cu));

    ClassOrInterfaceDeclaration decl = cu.getClassByName("Command").orElseThrow();
    // Inherited call resolves through the out-of-scope superclass...
    assertThat(cu.findAll(com.github.javaparser.ast.expr.MethodCallExpr.class).get(0).resolve()
            .declaringType().getQualifiedName())
        .isEqualTo("mod.conf.Configured");
    assertThat(decl.resolve().getAncestors().get(0).getQualifiedName()).isEqualTo("mod.conf.Configured");
    // ...while a miss inside the in-scope package never reaches the directory solver.
    int before = directory.calls;
    assertThat(fallback.tryToSolveType("mod.fs.DoesNotExist").isSolved()).isFalse();
    assertThat(fallback.tryToSolveType("mod.fs.Command.Nested").isSolved()).isFalse();
    assertThat(directory.calls).isEqualTo(before);
    assertThat(fallback.tryToSolveType("mod.conf.Configured").isSolved()).isTrue();
    assertThat(directory.calls).isEqualTo(before + 1);
  }

  /** Counts lookups so the test can prove the directory solver was (not) consulted. */
  private static final class CountingSolver implements com.github.javaparser.resolution.TypeSolver {
    private final com.github.javaparser.resolution.TypeSolver inner;
    int calls;

    CountingSolver(com.github.javaparser.resolution.TypeSolver inner) {
      this.inner = inner;
    }

    @Override
    public com.github.javaparser.resolution.model.SymbolReference<
            com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration>
        tryToSolveType(String name) {
      calls++;
      return inner.tryToSolveType(name);
    }

    @Override
    public com.github.javaparser.resolution.TypeSolver getParent() {
      return inner.getParent();
    }

    @Override
    public void setParent(com.github.javaparser.resolution.TypeSolver parent) {
      inner.setParent(parent);
    }
  }
}
