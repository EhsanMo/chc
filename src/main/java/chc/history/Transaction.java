package chc.history;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One commit's history-mining record: what changed, and which top-level type entities that
 * implies. Merge commits ({@code parentCount > 1}) are recorded with empty {@code changedFiles}/
 * {@code entities} — their diff is never computed because {@link FilterStack} drops them
 * unconditionally, and diffing a merge against every parent is wasted work no part of the analysis needs.
 *
 * <p>{@code nestedTypeCount} is how many nested/inner type declarations {@link EntityExtractor}
 * saw (and excluded from {@code entities}) across this commit's changed files — an aggregate for
 * the filter-stack report's {@code innerClassEntitiesExcluded}, not a per-commit drop.
 *
 * <p>{@code topLevelFqnsByPath} is the per-file counterpart of {@code entities} — each changed
 * {@code .java} file's own top-level FQNs, keyed by its path in this revision — so callers that
 * need a file's FQNs (e.g. {@code chc.propagation.EdgeBirthFinder}) don't have to re-parse a blob
 * {@link HistoryExtractor} already parsed once.
 */
public record Transaction(
    String sha,
    String message,
    Instant commitTime,
    int parentCount,
    List<ChangedFile> changedFiles,
    Set<String> entities,
    int nestedTypeCount,
    Map<String, Set<String>> topLevelFqnsByPath) {

  /** Compatibility constructor for callers built before {@code topLevelFqnsByPath} existed. */
  public Transaction(
      String sha,
      String message,
      Instant commitTime,
      int parentCount,
      List<ChangedFile> changedFiles,
      Set<String> entities,
      int nestedTypeCount) {
    this(sha, message, commitTime, parentCount, changedFiles, entities, nestedTypeCount, Map.of());
  }
}
