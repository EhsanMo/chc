package chc.history;

import org.eclipse.jgit.diff.DiffEntry;

/** A file's change kind within a commit, decoupled from JGit's own {@link DiffEntry.ChangeType}. */
public enum ChangeKind {
  ADD,
  MODIFY,
  DELETE,
  RENAME,
  COPY;

  public static ChangeKind from(DiffEntry.ChangeType jgitType) {
    return switch (jgitType) {
      case ADD -> ADD;
      case MODIFY -> MODIFY;
      case DELETE -> DELETE;
      case RENAME -> RENAME;
      case COPY -> COPY;
    };
  }
}
