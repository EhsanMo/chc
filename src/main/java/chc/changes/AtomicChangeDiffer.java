package chc.changes;

import chc.history.AnalysisScope;
import chc.history.ChangedFile;
import chc.history.Transaction;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiConsumer;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * Facade: decomposes one {@link Transaction}'s edit into its full Chianti atomic-change set.
 * Reads old/new blobs read-only via JGit (same {@code TreeWalk.forPath} pattern {@code
 * HistoryExtractor} uses — no checkout of the target repo), builds {@link ClassSnapshot} maps,
 * runs {@link MemberDiffer}, then runs {@link DispatchResolver} only when the member diff found
 * at least one dispatch-relevant change (the common pure-body-edit commit skips whole-program
 * resolution entirely). Whole-program resolution reads both revisions' trees through one {@link
 * TypeHierarchyIndex} shared across every call on this instance — so {@code RepoScorer} must use
 * a single differ per run for the per-blob cache to pay off.
 */
public final class AtomicChangeDiffer {

  private static final String JAVA_SUFFIX = ".java";

  /** Cumulative thread-time counters for -Dchc.timing profiling (no effect on outputs). */
  public static final LongAdder SNAPSHOT_NS = new LongAdder();
  public static final LongAdder MEMBER_NS = new LongAdder();
  public static final LongAdder DISPATCH_NS = new LongAdder();
  public static final LongAdder DISPATCH_CALLS = new LongAdder();
  public static final LongAdder DIFF_CALLS = new LongAdder();

  private final TypeHierarchyIndex hierarchyIndex;

  /** Optional tap on each transaction's snapshots in {@link #diff}; null by default. */
  private BiConsumer<Transaction, Snapshots> snapshotObserver;

  public AtomicChangeDiffer() {
    this(new TypeHierarchyIndex());
  }

  /**
   * Share {@code hierarchyIndex} with the {@code HistoryExtractor} of the same run: history has
   * already parsed every blob a commit introduced, so the whole-tree sides built here cost no
   * parse at all.
   */
  public AtomicChangeDiffer(TypeHierarchyIndex hierarchyIndex) {
    this.hierarchyIndex = hierarchyIndex;
  }

  /** Calls {@code observer} with each transaction's snapshots as {@link #diff} parses them. */
  public AtomicChangeDiffer withSnapshotObserver(BiConsumer<Transaction, Snapshots> observer) {
    this.snapshotObserver = observer;
    return this;
  }

  /** Both revisions' class snapshots for one transaction, keyed by type FQN. */
  public record Snapshots(Map<String, ClassSnapshot> oldByFqn, Map<String, ClassSnapshot> newByFqn) {}

  /**
   * Reads and parses both revisions of every {@code .java} file this transaction touched.
   * Shared by {@link #diff} and {@code chc.history.InterfaceStabilityCalculator}, which
   * only needs the before/after member shape of one class, not the full atomic-change set.
   */
  public static Snapshots snapshotsFor(Path repoPath, Transaction transaction) throws IOException {
    try (Repository repository = new FileRepositoryBuilder().findGitDir(repoPath.toFile()).build();
        RevWalk walk = new RevWalk(repository)) {
      ObjectId commitId = repository.resolve(transaction.sha());
      if (commitId == null) {
        return new Snapshots(Map.of(), Map.of());
      }
      RevCommit commit = walk.parseCommit(commitId);
      RevTree newTree = commit.getTree();
      RevTree oldTree = null;
      if (commit.getParentCount() > 0) {
        oldTree = walk.parseCommit(commit.getParent(0)).getTree();
      }

      Map<String, ClassSnapshot> oldByFqn = new LinkedHashMap<>();
      Map<String, ClassSnapshot> newByFqn = new LinkedHashMap<>();
      for (ChangedFile file : transaction.changedFiles()) {
        if (!file.path().endsWith(JAVA_SUFFIX)) {
          continue;
        }
        switch (file.kind()) {
          case ADD -> mergeBlob(newByFqn, repository, newTree, file.path());
          case DELETE -> mergeBlob(oldByFqn, repository, oldTree, file.path());
          case RENAME, COPY ->
              mergeRenamedBlob(
                  oldByFqn, newByFqn, repository, oldTree, file.oldPath(), newTree, file.path());
          default -> {
            Map<String, ClassSnapshot>[] pair =
                readPair(repository, oldTree, file.path(), newTree, file.path());
            oldByFqn.putAll(pair[0]);
            newByFqn.putAll(pair[1]);
          }
        }
      }
      return new Snapshots(oldByFqn, newByFqn);
    }
  }

  public List<AtomicChange> diff(Path repoPath, Transaction transaction) throws IOException {
    try (Repository repository = new FileRepositoryBuilder().findGitDir(repoPath.toFile()).build();
        RevWalk walk = new RevWalk(repository)) {
      ObjectId commitId = repository.resolve(transaction.sha());
      if (commitId == null) {
        return List.of();
      }
      RevCommit commit = walk.parseCommit(commitId);
      RevTree newTree = commit.getTree();
      RevTree oldTree = null;
      if (commit.getParentCount() > 0) {
        oldTree = walk.parseCommit(commit.getParent(0)).getTree();
      }

      long t0 = System.nanoTime();
      Snapshots snapshots = snapshotsFor(repoPath, transaction);
      long t1 = System.nanoTime();
      if (snapshotObserver != null) {
        snapshotObserver.accept(transaction, snapshots);
      }
      MemberDiffer.Result result = MemberDiffer.diff(snapshots.oldByFqn(), snapshots.newByFqn());
      long t2 = System.nanoTime();
      DIFF_CALLS.increment();
      SNAPSHOT_NS.add(t1 - t0);
      MEMBER_NS.add(t2 - t1);
      List<AtomicChange> changes = new ArrayList<>(result.changes());

      if (!result.dispatchRelevantFqns().isEmpty() && oldTree != null) {
        String scopePath = AnalysisScope.relativeTo(repository, repoPath);
        DISPATCH_CALLS.increment();
        long t3 = System.nanoTime();
        changes.addAll(
            DispatchResolver.resolve(
                hierarchyIndex.sideOf(repository, oldTree, scopePath),
                hierarchyIndex.sideOf(repository, newTree, scopePath),
                result.dispatchRelevantFqns()));
        DISPATCH_NS.add(System.nanoTime() - t3);
      }
      return changes;
    }
  }

  private static void mergeBlob(Map<String, ClassSnapshot> target, Repository repository, RevTree tree, String path)
      throws IOException {
    target.putAll(readBlob(repository, tree, path));
  }

  /**
   * A RENAME/COPY pairs the old path's snapshot as the {@code before} state of whichever FQN the
   * new path declares — the class's identity follows the file across the rename, not its own
   * (possibly also renamed) FQN — so {@link chc.history.InterfaceStabilityCalculator#interfaceChanged}
   * compares shapes instead of treating the new FQN as a fresh {@code ADD}. Every snapshot from
   * both revisions is kept under its own FQN regardless (nested types included — a nested type's
   * FQN moves with its enclosing rename too and is not itself paired); the extra pairing entry is
   * added only when each side declares exactly one <em>top-level</em> type, so a file with nested
   * types isn't disqualified by {@link ClassSnapshotExtractor}'s flat, nesting-inclusive map.
   */
  private static void mergeRenamedBlob(
      Map<String, ClassSnapshot> oldByFqn,
      Map<String, ClassSnapshot> newByFqn,
      Repository repository,
      RevTree oldTree,
      String oldPath,
      RevTree newTree,
      String newPath)
      throws IOException {
    Map<String, ClassSnapshot>[] pair = readPair(repository, oldTree, oldPath, newTree, newPath);
    Map<String, ClassSnapshot> oldSnapshots = pair[0];
    Map<String, ClassSnapshot> newSnapshots = pair[1];
    oldByFqn.putAll(oldSnapshots);
    newByFqn.putAll(newSnapshots);
    Set<String> oldTopLevel = topLevelFqns(oldSnapshots);
    Set<String> newTopLevel = topLevelFqns(newSnapshots);
    if (oldTopLevel.size() == 1 && newTopLevel.size() == 1) {
      ClassSnapshot oldTopLevelSnapshot = oldSnapshots.get(oldTopLevel.iterator().next());
      oldByFqn.put(newTopLevel.iterator().next(), oldTopLevelSnapshot);
    }
  }

  /**
   * The subset of {@code snapshots}' keys that are top-level types, not nested ones — {@link
   * ClassSnapshotExtractor} keys nested types as {@code enclosingFqn + "." + simpleName}, so a
   * key is nested iff some other key in the same map is a dotted prefix of it.
   */
  private static Set<String> topLevelFqns(Map<String, ClassSnapshot> snapshots) {
    Set<String> topLevel = new LinkedHashSet<>();
    outer:
    for (String fqn : snapshots.keySet()) {
      for (String other : snapshots.keySet()) {
        if (!other.equals(fqn) && fqn.startsWith(other + ".")) {
          continue outer;
        }
      }
      topLevel.add(fqn);
    }
    return topLevel;
  }

  private static Map<String, ClassSnapshot> readBlob(Repository repository, RevTree tree, String path)
      throws IOException {
    byte[] blob = blobBytes(repository, tree, path);
    return blob == null ? Map.of() : ClassSnapshotExtractor.extract(path, blob);
  }

  private static byte[] blobBytes(Repository repository, RevTree tree, String path)
      throws IOException {
    if (tree == null) {
      return null;
    }
    try (TreeWalk treeWalk = TreeWalk.forPath(repository, path, tree)) {
      return treeWalk == null ? null : repository.open(treeWalk.getObjectId(0)).getBytes();
    }
  }

  /**
   * Snapshots of both sides of one file. When both revisions exist, method bodies that are
   * byte-identical on both sides are replaced by {@code {}} before parsing ({@link BodyStubber}):
   * MemberDiffer would find them unchanged anyway, and no snapshot consumer reads a body.
   */
  @SuppressWarnings("unchecked")
  private static Map<String, ClassSnapshot>[] readPair(
      Repository repository, RevTree oldTree, String oldPath, RevTree newTree, String newPath)
      throws IOException {
    byte[] oldBlob = blobBytes(repository, oldTree, oldPath);
    byte[] newBlob = blobBytes(repository, newTree, newPath);
    Map<String, ClassSnapshot> oldSnap;
    Map<String, ClassSnapshot> newSnap;
    if (oldBlob != null && newBlob != null && BodyStubber.enabled()) {
      String[] stubbed =
          BodyStubber.stub(
              new String(oldBlob, StandardCharsets.UTF_8),
              new String(newBlob, StandardCharsets.UTF_8));
      oldSnap = ClassSnapshotExtractor.extract(oldPath, stubbed[0].getBytes(StandardCharsets.UTF_8));
      newSnap = ClassSnapshotExtractor.extract(newPath, stubbed[1].getBytes(StandardCharsets.UTF_8));
    } else {
      oldSnap = oldBlob == null ? Map.of() : ClassSnapshotExtractor.extract(oldPath, oldBlob);
      newSnap = newBlob == null ? Map.of() : ClassSnapshotExtractor.extract(newPath, newBlob);
    }
    return new Map[] {oldSnap, newSnap};
  }
}
