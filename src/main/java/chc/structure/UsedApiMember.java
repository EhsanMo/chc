package chc.structure;

/**
 * One resolved reference from a client into a server's API (the used-API surface),
 * keyed structurally so the classifier can join it against {@code
 * chc.changes.AtomicChange} without re-parsing formatted strings.
 */
public sealed interface UsedApiMember {

  /**
   * extends / implements / a field's declared type / a local-variable or parameter type.
   * {@code site} distinguishes independent declaration sites referencing the same server type
   * (e.g. two different client fields both typed {@code Server}) so they don't collapse into one
   * used-API-surface entry — see Coupling.4/.5 in {@code StructuralCouplingPropertiesTest}.
   */
  record TypeLevel(String serverFqn, String site) implements UsedApiMember {}

  record MethodLevel(String serverFqn, String methodName) implements UsedApiMember {}

  record FieldLevel(String serverFqn, String fieldName) implements UsedApiMember {}
}
