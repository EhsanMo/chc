package chc.shield;

import chc.patterns.PatternDetector;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * Writes one commit's production {@code .java} files into a scratch directory, preserving
 * repo-relative paths, so {@link PatternDetector} sees exactly the tree it filters by path. Reads
 * the repository through JGit only; nothing is checked out in it.
 */
final class SnapshotExporter {

  private SnapshotExporter() {}

  static int export(Repository repository, String sha, Path target) throws IOException {
    int written = 0;
    try (RevWalk walk = new RevWalk(repository);
        TreeWalk tw = new TreeWalk(repository)) {
      RevCommit commit = walk.parseCommit(ObjectId.fromString(sha));
      tw.addTree(commit.getTree());
      tw.setRecursive(true);
      while (tw.next()) {
        String path = tw.getPathString();
        if (!path.endsWith(".java") || PatternDetector.isNonProductionSource(Path.of(path))) {
          continue;
        }
        Path out = target.resolve(path).normalize();
        if (!out.startsWith(target.normalize())) {
          throw new IOException("Tree path escapes the snapshot directory: " + path);
        }
        Files.createDirectories(out.getParent());
        // Lexical check above is not enough if a parent directory is a symlink: resolve it too.
        if (!out.getParent().toRealPath().startsWith(target.toRealPath())) {
          throw new IOException("Tree path escapes the snapshot directory: " + path);
        }
        Files.write(out, repository.open(tw.getObjectId(0)).getBytes());
        written++;
      }
    }
    return written;
  }
}
