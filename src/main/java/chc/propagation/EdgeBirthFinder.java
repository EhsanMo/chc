package chc.propagation;

import chc.history.ChangeKind;
import chc.history.ChangedFile;
import chc.history.Transaction;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * The edge-birth commit: the earliest commit at which a (client, server) structural edge already
 * existed, detected as the oldest historical revision of the client's own declaring file whose
 * source text already references the server's simple name.
 *
 * <p>Reads blobs directly from JGit's object database (read-only, {@code git show <sha>:<path>}
 * equivalent: no checkout, no worktree), mirroring {@code chc.history.HistoryExtractor}'s own
 * blob-reading pattern. That method is {@code private}, so blob reading is implemented here
 * independently rather than reused. Each file's top-level FQNs, though, come from
 * {@link Transaction#topLevelFqnsByPath()}: {@code HistoryExtractor} already parsed every changed
 * file once to build it, so this class never re-parses a blob with {@code EntityExtractor}/JavaParser
 * itself.
 *
 * <p>Walks history exactly once, resolving every (client, server) pair's edge-birth in the same pass
 * instead of first materializing every client's full revision history and searching it afterward.
 * That two-phase shape retained every decoded revision's full source text for the whole run, which
 * ran out of memory on real repos (Hadoop's {@code fs} package, even a 25-file Netty module). Here,
 * a revision's source text is decoded only when a still-unresolved pair might match it, and it is
 * never retained past that check.
 */
public final class EdgeBirthFinder {

  /** One historical revision of a client entity's declaring file: commit + full source text. */
  public record Revision(String sha, Instant commitTime, String sourceText) {}

  /**
   * The batched edge-birth search: for every client FQN and every one of its candidate server simple
   * names in {@code serverSimpleNamesByClientFqn}, the oldest revision of the client's own declaring
   * file whose source text already references that simple name as a whole word. It is found by a
   * single chronological walk of {@code allTransactions} (which must already be oldest-first, as
   * {@code HistoryExtractor.extract} returns it). A (client, server) pair absent from the returned
   * map's inner map means the edge predates every captured revision: the file already referenced
   * the server the very first time it was touched, or the client was never touched in the walked
   * history. Callers fall back to scoring the pair's entire history, per the documented fallback.
   *
   * <p>Whole-word simple-name matching, not an imported-FQN check: a class can reference another
   * top-level type in its own package with no import statement at all. This can false-positive on
   * an unrelated identifier that happens to share the server's simple name. That is a documented,
   * bounded approximation, the same honesty pattern as CBO'/RFC's name-based proxies.
   *
   * <p>{@code DELETE} entries are skipped (no content), as are non-{@code .java} files.
   */
  public Map<String, Map<String, Revision>> findEdgeBirths(
      Path repoPath,
      List<Transaction> allTransactions,
      Map<String, Set<String>> serverSimpleNamesByClientFqn)
      throws IOException {
    Map<String, Set<String>> pending = new LinkedHashMap<>();
    Map<String, Map<String, Revision>> result = new LinkedHashMap<>();
    Map<String, Pattern> patternBySimpleName = new LinkedHashMap<>();
    for (Map.Entry<String, Set<String>> entry : serverSimpleNamesByClientFqn.entrySet()) {
      pending.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
      result.put(entry.getKey(), new LinkedHashMap<>());
      for (String serverSimpleName : entry.getValue()) {
        patternBySimpleName.computeIfAbsent(
            serverSimpleName, name -> Pattern.compile("\\b" + Pattern.quote(name) + "\\b"));
      }
    }

    int remainingPairs = pending.values().stream().mapToInt(Set::size).sum();
    try (Repository repository = new FileRepositoryBuilder().findGitDir(repoPath.toFile()).build();
        RevWalk revWalk = new RevWalk(repository)) {
      for (Transaction transaction : allTransactions) {
        if (remainingPairs == 0) {
          break;
        }
        RevCommit commit = revWalk.parseCommit(ObjectId.fromString(transaction.sha()));
        RevTree tree = commit.getTree();
        for (ChangedFile file : transaction.changedFiles()) {
          if (file.kind() == ChangeKind.DELETE || !file.path().endsWith(".java")) {
            continue;
          }
          byte[] content = readBlob(repository, tree, file.path());
          if (content == null) {
            continue;
          }
          Set<String> topLevelFqns =
              transaction.topLevelFqnsByPath().getOrDefault(file.path(), Set.of());
          String sourceText = null;
          for (String fqn : topLevelFqns) {
            Set<String> remaining = pending.get(fqn);
            if (remaining == null || remaining.isEmpty()) {
              continue;
            }
            if (sourceText == null) {
              sourceText = new String(content, StandardCharsets.UTF_8);
            }
            Revision revision = new Revision(transaction.sha(), transaction.commitTime(), sourceText);
            for (var it = remaining.iterator(); it.hasNext(); ) {
              String serverSimpleName = it.next();
              if (patternBySimpleName.get(serverSimpleName).matcher(sourceText).find()) {
                result.get(fqn).put(serverSimpleName, revision);
                it.remove();
                remainingPairs--;
              }
            }
          }
        }
      }
    }
    return result;
  }

  private byte[] readBlob(Repository repository, RevTree tree, String path) throws IOException {
    try (TreeWalk treeWalk = TreeWalk.forPath(repository, path, tree)) {
      if (treeWalk == null) {
        return null;
      }
      ObjectId blobId = treeWalk.getObjectId(0);
      return repository.open(blobId).getBytes();
    }
  }
}
