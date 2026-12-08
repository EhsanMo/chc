package chc.history;

/**
 * One file touched by a commit, relative to the repo root. {@code oldPath} is the pre-change
 * path for {@link ChangeKind#RENAME}/{@link ChangeKind#COPY} (source path), {@code null} for
 * every other kind.
 */
public record ChangedFile(String path, ChangeKind kind, String oldPath) {

  /** Compatibility constructor for callers built before {@code oldPath} existed. */
  public ChangedFile(String path, ChangeKind kind) {
    this(path, kind, null);
  }
}
