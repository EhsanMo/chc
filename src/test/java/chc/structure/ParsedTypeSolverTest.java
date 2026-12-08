package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@link ParsedTypeSolver} answers the symbol solver's type lookups from compilation units the
 * caller already parsed, so a graph build parses each file exactly once instead of once itself
 * and once more inside {@code JavaParserTypeSolver}. It must be usable from inside the very
 * {@link ParserConfiguration} used to parse those units (register after parsing).
 */
final class ParsedTypeSolverTest {

  private static CompilationUnit parse(JavaParser parser, String source) {
    return parser.parse(source).getResult().orElseThrow();
  }

  @Test
  void resolvesTopLevelNestedAndUnknownTypes() {
    ParsedTypeSolver solver = new ParsedTypeSolver();
    ParserConfiguration configuration = TypeSolvers.configurationFor(solver);
    JavaParser parser = new JavaParser(configuration);

    CompilationUnit outer =
        parse(parser, "package pkg;\npublic class Outer {\n  public static class Inner {\n  }\n}\n");
    CompilationUnit plain = parse(parser, "package other;\nclass Plain {\n}\n");
    solver.registerAll(List.of(outer, plain));

    SymbolReference<ResolvedReferenceTypeDeclaration> inner = solver.tryToSolveType("pkg.Outer.Inner");
    assertThat(inner.isSolved()).isTrue();
    assertThat(inner.getCorrespondingDeclaration().getQualifiedName()).isEqualTo("pkg.Outer.Inner");
    assertThat(solver.tryToSolveType("other.Plain").isSolved()).isTrue();
    assertThat(solver.tryToSolveType("pkg").isSolved()).isFalse();
    assertThat(solver.tryToSolveType("nope.Missing").isSolved()).isFalse();
    // JDK types still come from the reflection solver in the combined chain.
    assertThat(solver.getParent()).isNotNull();
  }

  @Test
  void methodCallsResolveAcrossUnitsWithoutReparsing() {
    ParsedTypeSolver solver = new ParsedTypeSolver();
    JavaParser parser = new JavaParser(TypeSolvers.configurationFor(solver));

    CompilationUnit server =
        parse(parser, "package pkg;\npublic class Server {\n  public void serve() {\n  }\n}\n");
    CompilationUnit client =
        parse(
            parser,
            "package pkg;\nclass Client {\n  void go(Server s) {\n    s.serve();\n    \"x\".length();\n  }\n}\n");
    solver.registerAll(List.of(server, client));

    List<MethodCallExpr> calls = client.findAll(MethodCallExpr.class);
    assertThat(calls.get(0).resolve().declaringType().getQualifiedName()).isEqualTo("pkg.Server");
    assertThat(calls.get(1).resolve().declaringType().getQualifiedName()).isEqualTo("java.lang.String");
    // The declaration handed back is backed by the unit we registered, not a re-parse.
    ClassOrInterfaceDeclaration registered = server.getClassByName("Server").orElseThrow();
    assertThat(solver.tryToSolveType("pkg.Server").getCorrespondingDeclaration().toAst())
        .contains(registered);
  }

  @Test
  void firstRegisteredWinsOnDuplicateFqn() {
    ParsedTypeSolver solver = new ParsedTypeSolver();
    JavaParser parser = new JavaParser(TypeSolvers.configurationFor(solver));
    CompilationUnit first = parse(parser, "package pkg;\nclass Dup {\n  void a() {\n  }\n}\n");
    CompilationUnit second = parse(parser, "package pkg;\nclass Dup {\n  void b() {\n  }\n}\n");
    solver.registerAll(List.of(first, second));

    ClassOrInterfaceDeclaration winner = first.getClassByName("Dup").orElseThrow();
    assertThat(solver.tryToSolveType("pkg.Dup").getCorrespondingDeclaration().toAst()).contains(winner);
  }
}
