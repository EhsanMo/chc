package chc.structure;

/**
 * Splits a pair's raw {@code ICP} weight into Lee et al.'s {@code IH-ICP}
 * (inheritance-related) and {@code NIH-ICP} (non-inheritance-related) components, per {@link
 * RelationshipKind}.
 */
public record IcpSplit(int ihIcp, int nihIcp) {

  public static IcpSplit of(RelationshipKind kind, int icpWeight) {
    return kind == RelationshipKind.ANCESTOR
        ? new IcpSplit(icpWeight, 0)
        : new IcpSplit(0, icpWeight);
  }
}
