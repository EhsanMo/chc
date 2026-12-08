package chc.structure;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A {@link TypeSolver} over compilation units the caller has already parsed. {@code
 * JavaParserTypeSolver} answers every lookup by locating and parsing the file itself, which repeats
 * a full parse of every file the graph build had just parsed (13.7 % of the whole-Netty build).
 * This solver answers from the units the caller already holds: it runs {@code
 * JavaParserFacade.get(this).getTypeDeclaration(node)} against a map of those units.
 *
 * <p>Usage: construct, put it in a {@link TypeSolvers#configurationFor(ParsedTypeSolver)}, parse
 * every unit with that configuration, then {@link #registerAll}. Registration is first-wins per
 * FQN, in the order given, so callers pass units in a deterministic (file-walk) order. Lookups
 * are read-only and safe to run concurrently once registration is complete.
 */
public final class ParsedTypeSolver implements TypeSolver {

  private final Map<String, TypeDeclaration<?>> typesByFqn = new ConcurrentHashMap<>();
  private final Map<String, SymbolReference<ResolvedReferenceTypeDeclaration>> solved =
      new ConcurrentHashMap<>();
  private final Set<String> packages = ConcurrentHashMap.newKeySet();
  private TypeSolver parent;

  /**
   * Whether {@code name} lies under a package some registered unit declared. A scope is a
   * directory subtree, so once a package is in scope every type and subpackage beneath it (in
   * that source root) is too — this solver's answer for such a name is final.
   */
  public boolean coversPackageOf(String name) {
    int dot = name.lastIndexOf('.');
    while (dot > 0) {
      String prefix = name.substring(0, dot);
      if (packages.contains(prefix)) {
        return true;
      }
      dot = prefix.lastIndexOf('.');
    }
    return false;
  }

  /** Registers every top-level and nested type in {@code units}; an FQN seen before keeps its first. */
  public void registerAll(Collection<CompilationUnit> units) {
    for (CompilationUnit cu : units) {
      packages.add(cu.getPackageDeclaration().map(pd -> pd.getNameAsString()).orElse(""));
      String prefix = cu.getPackageDeclaration().map(pd -> pd.getNameAsString() + ".").orElse("");
      for (TypeDeclaration<?> type : cu.getTypes()) {
        register(type, prefix + type.getNameAsString());
      }
    }
  }

  private void register(TypeDeclaration<?> type, String fqn) {
    typesByFqn.putIfAbsent(fqn, type);
    for (BodyDeclaration<?> member : type.getMembers()) {
      if (member instanceof TypeDeclaration<?> nested) {
        register(nested, fqn + "." + nested.getNameAsString());
      }
    }
  }

  @Override
  public SymbolReference<ResolvedReferenceTypeDeclaration> tryToSolveType(String name) {
    SymbolReference<ResolvedReferenceTypeDeclaration> cached = solved.get(name);
    if (cached != null) {
      return cached;
    }
    TypeDeclaration<?> type = typesByFqn.get(name);
    SymbolReference<ResolvedReferenceTypeDeclaration> result =
        type == null
            ? SymbolReference.unsolved()
            : SymbolReference.solved(JavaParserFacade.get(this).getTypeDeclaration(type));
    SymbolReference<ResolvedReferenceTypeDeclaration> winner = solved.putIfAbsent(name, result);
    return winner == null ? result : winner;
  }

  @Override
  public TypeSolver getParent() {
    return parent;
  }

  @Override
  public void setParent(TypeSolver parent) {
    this.parent = parent;
  }
}
