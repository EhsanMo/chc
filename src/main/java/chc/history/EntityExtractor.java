package chc.history;

import chc.changes.TypeHierarchyIndex;
import java.util.Set;

/**
 * Lists a single revision of a {@code .java} file's top-level type declarations as FQNs.
 * Nested/inner types are deliberately excluded from the result — {@code CompilationUnit#getTypes()}
 * returns top-level declarations only, so this <em>is</em> D'Ambros's inner-class filter, not a
 * post-hoc drop. No {@code SymbolSolver}: only needs the set of type names touched by a
 * commit, not resolved cross-file references. The parse itself lives in {@link
 * TypeHierarchyIndex}, so a blob parsed for history is never parsed again for dispatch.
 */
public final class EntityExtractor {

  private EntityExtractor() {}

  /** Top-level type FQNs declared in the file, plus how many nested type declarations existed. */
  public record Result(Set<String> topLevelFqns, int nestedTypeCount) {}

  public static Result extract(String path, byte[] source) {
    return from(TypeHierarchyIndex.parse(path, source));
  }

  /** The history view of one blob's facts — the same parse the dispatch resolver later reuses. */
  public static Result from(TypeHierarchyIndex.FileFacts facts) {
    return new Result(facts.topLevelFqns(), facts.nestedTypeCount());
  }
}
