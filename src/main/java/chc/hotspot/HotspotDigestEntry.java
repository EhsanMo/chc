package chc.hotspot;

import java.util.List;

/**
 * One row of the ranked hotspot digest ({@link HotspotDigest}): an entity (class FQN or package
 * name) named by at least one {@link HotspotFinding}.
 *
 * @param entity the class FQN or package name
 * @param flags distinct {@link HotspotType}s the entity appears in, in enum order
 * @param findingCount number of findings whose members include the entity
 * @param coChangeSupport highest same-commit co-change count between this entity and another
 *     member of one of its findings; {@code null} for a package (a member of a PACKAGE_CYCLE
 *     finding) or when no such pair has a count
 * @param structuralDependents {@code ClassMetrics.ca()} for a class; {@code null} for a package or
 *     when the class has no {@code ClassMetrics} row
 */
public record HotspotDigestEntry(
    String entity,
    List<HotspotType> flags,
    int findingCount,
    Integer coChangeSupport,
    Integer structuralDependents) {

  public HotspotDigestEntry {
    flags = List.copyOf(flags);
  }
}
