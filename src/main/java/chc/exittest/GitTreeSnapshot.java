package chc.exittest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * Writes a commit's {@code .java} blobs to a scratch directory, read-only against the source
 * repo &mdash; same {@code TreeWalk}/{@code RevWalk} pattern {@code chc.history.HistoryExtractor}
 * and {@code chc.changes.AtomicChangeDiffer} already use, never {@code git checkout} or {@code
 * git worktree add}. Used by the exit-test harness
 * to measure structure at a past commit ({@code t2})
 * without a checkout of the corpus repo, which must stay read-only.
 *
 * <p>Only {@code .java} files are written: every structural reader this harness runs against the
 * snapshot ({@code StructuralGraphBuilder}, {@code ClassMetricsCalculator}, {@code SlocCounter})
 * only ever looks at {@code .java} files under its root, so the snapshot need not reproduce the
 * rest of the tree.
 */
public final class GitTreeSnapshot {

  private GitTreeSnapshot() {}

  /**
   * Writes every {@code .java} blob reachable from {@code sha} to {@code destDir} (created if
   * absent), preserving relative paths. Returns {@code destDir}.
   */
  public static Path writeJavaFiles(Path repoRoot, String sha, Path destDir) throws IOException {
    Files.createDirectories(destDir);
    try (Repository repository = new FileRepositoryBuilder().findGitDir(repoRoot.toFile()).build();
        RevWalk revWalk = new RevWalk(repository)) {
      ObjectId commitId = repository.resolve(sha);
      if (commitId == null) {
        throw new IOException("Unresolvable commit: " + sha);
      }
      RevCommit commit = revWalk.parseCommit(commitId);
      try (TreeWalk treeWalk = new TreeWalk(repository)) {
        treeWalk.addTree(commit.getTree());
        treeWalk.setRecursive(true);
        while (treeWalk.next()) {
          String path = treeWalk.getPathString();
          if (!path.endsWith(".java")) {
            continue;
          }
          ObjectId blobId = treeWalk.getObjectId(0);
          byte[] blob = repository.open(blobId).getBytes();
          Path target = destDir.resolve(path).normalize();
          if (!target.startsWith(destDir.normalize())) {
            throw new IOException("Tree path escapes the snapshot directory: " + path);
          }
          // Two tree entries differing only in case are legal in git but collide on a
          // case-insensitive filesystem (macOS's default) — fail loudly rather than silently
          // dropping one class from the snapshot.
          if (Files.exists(target)) {
            throw new IOException(
                "Case-insensitive path collision writing " + sha + ":" + path + " to " + target);
          }
          Files.createDirectories(target.getParent());
          // Lexical check above is not enough if a parent directory is a symlink: resolve it too.
          if (!target.getParent().toRealPath().startsWith(destDir.toRealPath())) {
            throw new IOException("Tree path escapes the snapshot directory: " + path);
          }
          Files.write(target, blob);
        }
      }
    } catch (IllegalArgumentException e) {
      throw new IOException("Not a git repository: " + repoRoot, e);
    }
    return destDir;
  }

  /** Cleans up a scratch snapshot, logging failures so they cannot mask analysis errors. */
  public static void cleanUp(Path dir, String description) {
    if (!Files.exists(dir)) {
      return;
    }
    try (var walk = Files.walk(dir)) {
      for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
        if (!path.toFile().delete()) {
          System.err.println("Failed to delete " + description + " scratch path " + path);
        }
      }
    } catch (IOException | UncheckedIOException e) {
      System.err.println(
          "Failed to clean up " + description + " scratch dir " + dir + ": " + e.getMessage());
    }
  }
}
