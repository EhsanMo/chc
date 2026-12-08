package chc.structure;

/**
 * Classifies a pair's client&rarr;server relationship for Briand's roll-ups. {@code
 * ANCESTOR} &mdash; server is a transitive ancestor of client (client extends/implements
 * server, directly or transitively, computed by {@link StructuralGraphBuilder} after its
 * single AST walk). Every other in-project pair is {@code OTHER}, including the reverse
 * direction (server is an ancestor of client) &mdash; Briand's suite has no dedicated
 * bucket for that; only the subclass-imports-from-superclass direction is named.
 *
 * <p>Briand's original suite also names {@code FRIEND}/{@code INVERSE_FRIEND} (feeding
 * {@code IFCAIC/IFCMIC/IFMMIC} and {@code FCAEC/FCMEC/FMMEC}) &mdash; a C++-only concept
 * with no Java equivalent. Rather than modelling them as always-empty enum constants,
 * those six roll-ups are hardcoded to zero in {@link BriandRollup#of}; see its Javadoc.
 */
public enum RelationshipKind {
  ANCESTOR,
  OTHER
}
