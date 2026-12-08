package chc.shield;

import chc.patterns.PatternType;

/**
 * The chain (type, I, S). {@code mainCode} is true when both files sit under
 * {@code src/main/java/} (the main-code rule). {@code externalOnly} is set for ADAPTER chains
 * whose I declares supertypes but none that resolve to a project type.
 */
public record Chain(
    PatternType type,
    String intermediary,
    String inner,
    String intermediaryPath,
    String innerPath,
    boolean mainCode,
    boolean externalOnly) {

  /** Chain identity across snapshots. */
  public String key() {
    return type + "|" + intermediary + "|" + inner;
  }
}
