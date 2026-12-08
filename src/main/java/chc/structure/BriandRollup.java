package chc.structure;

/**
 * Buckets a pair's raw CA/CM/MM counts into Briand's 18 named roll-ups, per {@link
 * RelationshipKind}. Reporting stays per-pair, not per-class: a pair
 * populates exactly 2 of the 18 fields with its raw {@code ca}/{@code cm}/{@code mm} values,
 * under two labels for one interaction. An {@code ANCESTOR} pair (server is a transitive
 * ancestor of client) populates {@code A*IC} (import, on the client) and {@code D*EC} (export,
 * on the server) identically; an {@code OTHER} pair populates {@code O*IC} and {@code O*EC}
 * identically. The remaining 16 fields are 0 for that pair.
 *
 * <p>{@code IF*}/{@code F*} (Friend/Inverse-Friend) are permanently 0 for every pair &mdash;
 * Java has no {@code friend} concept, unlike the C++ codebases Briand's suite targets. See
 * {@link RelationshipKind}.
 */
public record BriandRollup(
    int acaic, int acmic, int ammic,
    int ocaic, int ocmic, int ommic,
    int ifcaic, int ifcmic, int ifmmic,
    int dcaec, int dcmec, int dmmec,
    int fcaec, int fcmec, int fmmec,
    int ocaec, int ocmec, int ommec) {

  public static BriandRollup of(RelationshipKind kind, int ca, int cm, int mm) {
    boolean ancestor = kind == RelationshipKind.ANCESTOR;
    return new BriandRollup(
        ancestor ? ca : 0, ancestor ? cm : 0, ancestor ? mm : 0,
        ancestor ? 0 : ca, ancestor ? 0 : cm, ancestor ? 0 : mm,
        0, 0, 0,
        ancestor ? ca : 0, ancestor ? cm : 0, ancestor ? mm : 0,
        0, 0, 0,
        ancestor ? 0 : ca, ancestor ? 0 : cm, ancestor ? 0 : mm);
  }
}
