package chc.patterns;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/**
 * A detected design-pattern participation — a **report annotation only**.
 * Each instance is a {@link PatternType} plus a mapping from {@link PatternRole} to the set
 * of class FQNs occupying that role. One class may hold several roles across several
 * instances.
 *
 * <p>Identifier text may only tie-break between two structural matches — it may never gate
 * one. A test that renames every class to {@code C1…Cn} must still detect the same
 * instances.
 */
public record PatternInstance(PatternType type, Map<PatternRole, Set<String>> roles) {

  public PatternInstance {
    roles = Collections.unmodifiableMap(new EnumMap<>(roles));
  }

  /** Returns the set of class FQNs occupying the given role, or an empty set. */
  public Set<String> classesFor(PatternRole role) {
    return roles.getOrDefault(role, Set.of());
  }
}
