package chc.structure;

import chc.changes.ParserSupport;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import com.github.javaparser.resolution.TypeSolver;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Builds the {@link ParserConfiguration} shared by every parse call in a graph build. */
public final class TypeSolvers {

  /**
   * Drops JavaParser's process-global facade cache. {@code JavaParserFacade.instances} is a
   * WeakHashMap whose values strongly reference their own key (the type solver), so every AST
   * forest resolved through it stays reachable forever. Call after a build whose forest is no
   * longer needed (the leak made a second build OOM at 2 GB on Netty).
   */
  public static void releaseFacadeCache() {
    synchronized (com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade.class) {
      com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade.clearInstances();
    }
  }


  private TypeSolvers() {}

  /**
   * Configuration whose in-scope project types come from {@code parsed} — units the caller
   * parses with this very configuration and then registers — with a lazy, directory-backed
   * fallback over {@code sourceRoots} for types outside the in-scope packages (a scoped analysis
   * still sees the rest of its module, as it always did). JDK types resolve via reflection,
   * first, as before.
   */
  public static ParserConfiguration configurationFor(ParsedTypeSolver parsed, List<Path> sourceRoots) {
    ParserConfiguration configuration =
        ParserSupport.withoutValidation(new ParserConfiguration());
    List<TypeSolver> fallbacks = new ArrayList<>();
    for (Path root : sourceRoots) {
      fallbacks.add(new JavaParserTypeSolver(root, configuration));
    }
    return configurationFor(parsed, new OutOfScopeTypeSolver(parsed, fallbacks), configuration);
  }

  static ParserConfiguration configurationFor(ParsedTypeSolver parsed, OutOfScopeTypeSolver fallback) {
    ParserConfiguration configuration =
        ParserSupport.withoutValidation(new ParserConfiguration());
    return configurationFor(parsed, fallback, configuration);
  }

  private static ParserConfiguration configurationFor(
      ParsedTypeSolver parsed, OutOfScopeTypeSolver fallback, ParserConfiguration configuration) {
    CombinedTypeSolver combined = new CombinedTypeSolver();
    combined.add(new ReflectionTypeSolver());
    combined.add(parsed);
    combined.add(fallback);
    configuration.setSymbolResolver(new JavaSymbolSolver(combined));
    return configuration;
  }

  /** {@link #configurationFor(ParsedTypeSolver, List)} with no out-of-scope fallback. */
  public static ParserConfiguration configurationFor(ParsedTypeSolver parsed) {
    return configurationFor(parsed, List.of());
  }

  public static ParserConfiguration configurationFor(List<Path> sourceRoots) {
    ParserConfiguration configuration =
        ParserSupport.withoutValidation(new ParserConfiguration());

    CombinedTypeSolver combined = new CombinedTypeSolver();
    combined.add(new ReflectionTypeSolver());
    for (Path root : sourceRoots) {
      combined.add(new JavaParserTypeSolver(root, configuration));
    }
    configuration.setSymbolResolver(new JavaSymbolSolver(combined));
    return configuration;
  }
}
