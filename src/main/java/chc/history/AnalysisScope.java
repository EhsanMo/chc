package chc.history;

import java.io.File;
import java.nio.file.Path;
import org.eclipse.jgit.lib.Repository;

/**
 * The {@code chc analyze} root expressed as a repo-root-relative JGit path, shared by every
 * scope-aware scan of a target repo's history ({@link HistoryExtractor}'s diff/blob-read, {@code
 * chc.changes.AtomicChangeDiffer}'s dispatch-resolution checkout).
 */
public final class AnalysisScope {

  private AnalysisScope() {}

  /**
   * {@code repoPath} relative to the repository's work tree, in repo-root-relative JGit path
   * form — empty when {@code repoPath} is the work tree itself (the common case, and the only
   * shape every prior fixture/test exercised).
   */
  public static String relativeTo(Repository repository, Path repoPath) {
    Path workTree = repository.getWorkTree().toPath().toAbsolutePath().normalize();
    Path relative = workTree.relativize(repoPath.toAbsolutePath().normalize());
    String scopePath = relative.toString().replace(File.separatorChar, '/');
    return scopePath.equals(".") ? "" : scopePath;
  }
}
