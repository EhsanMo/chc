package chc.structure;

import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import java.util.List;

/**
 * Consults its delegates (directory-backed {@code JavaParserTypeSolver}s) only for names that are
 * <em>not</em> under any package the analysis already parsed in full. A scoped analysis (a
 * subdirectory of a module) still needs types from the rest of the module's source root, for
 * example {@code Command extends Configured} where {@code Configured} lives outside the scope,
 * exactly as it always did. But for a name inside an in-scope package, {@link ParsedTypeSolver} is
 * the authority: if it did not have the type, the type does not exist, and asking the delegate
 * would make it parse that whole package directory again looking for it (the "type solver
 * re-parse" cost). On a whole-repo analysis every package is in scope and the delegate is
 * effectively never asked.
 */
final class OutOfScopeTypeSolver implements TypeSolver {

  private final ParsedTypeSolver inScope;
  private final List<TypeSolver> delegates;
  private TypeSolver parent;

  /**
   * {@code inScope} is consulted live (its packages are known only after parsing, which happens
   * after this configuration exists); {@code delegates} are tried in order, first solved wins —
   * same as {@code CombinedTypeSolver}.
   */
  OutOfScopeTypeSolver(ParsedTypeSolver inScope, List<TypeSolver> delegates) {
    this.inScope = inScope;
    this.delegates = List.copyOf(delegates);
  }

  @Override
  public SymbolReference<ResolvedReferenceTypeDeclaration> tryToSolveType(String name) {
    if (inScope.coversPackageOf(name)) {
      return SymbolReference.unsolved();
    }
    for (TypeSolver delegate : delegates) {
      SymbolReference<ResolvedReferenceTypeDeclaration> result = delegate.tryToSolveType(name);
      if (result.isSolved()) {
        return result;
      }
    }
    return SymbolReference.unsolved();
  }

  @Override
  public TypeSolver getParent() {
    return parent;
  }

  /**
   * The delegates' declarations resolve further types through <em>their</em> root, so they must
   * hang off the same combined solver this one does — not off this wrapper.
   */
  @Override
  public void setParent(TypeSolver parent) {
    this.parent = parent;
    for (TypeSolver delegate : delegates) {
      delegate.setParent(parent);
    }
  }
}
