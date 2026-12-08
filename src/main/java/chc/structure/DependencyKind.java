package chc.structure;

/**
 * The ways a client can structurally depend on a server, tracked separately from the existing
 * relationship kinds so that each kind can later get its own hidden/exposed behaviour. A pair may
 * carry more than one kind at once.
 *
 * <p>{@code STATIC_IMPORT} is never recorded. Reliably resolving a static import's declaring class
 * needs a second pass with every parsed {@link com.github.javaparser.ast.CompilationUnit} held in
 * memory at once, which would bring back the memory pressure the {@code RepoScorer} pass was
 * restructured to avoid. It is documented as a known gap, same pattern as {@link RelationshipKind}'s
 * FRIEND/INVERSE_FRIEND.
 */
public enum DependencyKind {
  INHERITANCE,
  INTERFACE_IMPL,
  FIELD_TYPE,
  PARAM_TYPE,
  RETURN_TYPE,
  LOCAL_VAR,
  THROWS,
  ANNOTATION,
  GENERIC_BOUND,
  STATIC_IMPORT
}
