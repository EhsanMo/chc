package chc.history;

import chc.changes.TypeHierarchyIndex;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.eclipse.jgit.api.DiffCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.diff.DiffConfig;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.RenameDetector;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.treewalk.EmptyTreeIterator;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.PathFilter;

/**
 * Walks a target repo's commit history read-only (JGit only — no checkout, no worktree, no
 * write to the target repo) and returns one {@link Transaction} per commit, oldest first. Blob
 * content is read directly from JGit's object database (the native equivalent of {@code git show
 * <sha>:<path>}) and parsed in-memory once per blob via {@link TypeHierarchyIndex}; no {@code SymbolSolver}, no
 * scratch checkout — only changed-file/entity lists are needed, not resolved symbols.
 */
public final class HistoryExtractor {

  private static final String JAVA_SUFFIX = ".java";

  private final TypeHierarchyIndex blobIndex;

  public HistoryExtractor() {
    this(new TypeHierarchyIndex());
  }

  /**
   * Share {@code blobIndex} with the run's {@code AtomicChangeDiffer}: every blob parsed here for
   * its entity FQNs is exactly a blob the dispatch resolver will later need facts for.
   */
  public HistoryExtractor(TypeHierarchyIndex blobIndex) {
    this.blobIndex = blobIndex;
  }

  public List<Transaction> extract(Path repoPath) throws IOException, GitAPIException {
    try (Repository repository = openRepository(repoPath);
        Git git = new Git(repository);
        RevWalk walk = new RevWalk(repository)) {
      ObjectId head = repository.resolve("HEAD");
      if (head == null) {
        return List.of();
      }
      walk.markStart(walk.parseCommit(head));
      String scopePath = AnalysisScope.relativeTo(repository, repoPath);

      List<RevCommit> commits = new ArrayList<>();
      RevCommit next;
      while ((next = walk.next()) != null) {
        commits.add(next);
      }
      // Full traversal above parses every reachable commit's headers (tree + parents), so every
      // RevCommit here — including ones only reached via .getParent(i) below — is safe to read.
      commits.sort(Comparator.comparingInt(RevCommit::getCommitTime));

      // Each commit's diff + entity extraction is independent of every other commit's, and this
      // full unfiltered history walk is the dominant cost on a long-lived repo — fan it out
      // across cores. `repository`/`git` are safe to share for concurrent reads here: every call
      // below allocates its own TreeWalk/ObjectReader (the actual per-thread cursor state), never
      // reusing `walk`.
      int parallelism = Math.max(1, Runtime.getRuntime().availableProcessors());
      ExecutorService pool = Executors.newFixedThreadPool(parallelism);
      List<Transaction> transactions = new ArrayList<>(Collections.nCopies(commits.size(), null));
      try {
        List<Future<Transaction>> futures = new ArrayList<>(commits.size());
        for (RevCommit commit : commits) {
          futures.add(pool.submit(() -> toTransaction(git, repository, commit, scopePath)));
        }
        for (int i = 0; i < futures.size(); i++) {
          transactions.set(i, futures.get(i).get());
        }
      } catch (ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof IOException io) {
          throw io;
        }
        if (cause instanceof GitAPIException gitEx) {
          throw gitEx;
        }
        if (cause instanceof RuntimeException re) {
          throw re;
        }
        throw new IOException(cause);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("Interrupted while extracting history from " + repoPath, e);
      } finally {
        pool.shutdown();
      }
      return transactions;
    }
  }

  /**
   * The transaction of one commit, without walking the rest of the history. {@code rev} is anything
   * JGit resolves to a commit: a full or short SHA, HEAD, a branch or a tag.
   *
   * @return the transaction, or null if {@code rev} does not resolve
   */
  public Transaction extractCommit(Path repoPath, String rev) throws IOException, GitAPIException {
    try (Repository repository = openRepository(repoPath);
        Git git = new Git(repository);
        RevWalk walk = new RevWalk(repository)) {
      ObjectId id = repository.resolve(rev);
      if (id == null) {
        return null;
      }
      RevCommit commit = walk.parseCommit(id);
      // The diff reads each parent's tree, so the parents' headers must be parsed (extract() does
      // this for every commit through its full walk).
      for (int i = 0; i < commit.getParentCount(); i++) {
        walk.parseHeaders(commit.getParent(i));
      }
      return toTransaction(git, repository, commit, AnalysisScope.relativeTo(repository, repoPath));
    }
  }

  /** Opens the repository that contains {@code repoPath}; a directory outside any git work tree is an error. */
  private static Repository openRepository(Path repoPath) throws IOException {
    FileRepositoryBuilder builder = new FileRepositoryBuilder().findGitDir(repoPath.toFile());
    if (builder.getGitDir() == null) {
      throw new IOException("Not a git repository: " + repoPath);
    }
    return builder.build();
  }

  private Transaction toTransaction(
      Git git, Repository repository, RevCommit commit, String scopePath)
      throws IOException, GitAPIException {
    String sha = commit.getName();
    String message = commit.getShortMessage();
    Instant commitTime = Instant.ofEpochSecond(commit.getCommitTime());
    int parentCount = commit.getParentCount();

    if (parentCount > 1) {
      return new Transaction(sha, message, commitTime, parentCount, List.of(), Set.of(), 0);
    }

    List<DiffEntry> diffs = diff(git, repository, commit, parentCount, scopePath);

    List<ChangedFile> changedFiles = new ArrayList<>(diffs.size());
    Set<String> entities = new LinkedHashSet<>();
    Map<String, Set<String>> topLevelFqnsByPath = new LinkedHashMap<>();
    int nestedTypeCount = 0;

    for (DiffEntry entry : diffs) {
      ChangeKind kind = ChangeKind.from(entry.getChangeType());
      String displayPath = kind == ChangeKind.DELETE ? entry.getOldPath() : entry.getNewPath();
      String oldPath =
          (kind == ChangeKind.RENAME || kind == ChangeKind.COPY) ? entry.getOldPath() : null;
      changedFiles.add(new ChangedFile(displayPath, kind, oldPath));

      if (!displayPath.endsWith(JAVA_SUFFIX)) {
        continue;
      }
      RevTree sourceTree = kind == ChangeKind.DELETE ? commit.getParent(0).getTree() : commit.getTree();
      TypeHierarchyIndex.FileFacts facts = blobFacts(repository, sourceTree, displayPath);
      if (facts == null) {
        continue;
      }
      EntityExtractor.Result result = EntityExtractor.from(facts);
      entities.addAll(result.topLevelFqns());
      topLevelFqnsByPath.put(displayPath, result.topLevelFqns());
      nestedTypeCount += result.nestedTypeCount();
    }

    return new Transaction(
        sha, message, commitTime, parentCount, changedFiles, entities, nestedTypeCount,
        topLevelFqnsByPath);
  }

  private List<DiffEntry> diff(
      Git git, Repository repository, RevCommit commit, int parentCount, String scopePath)
      throws IOException, GitAPIException {
    try (ObjectReader reader = repository.newObjectReader()) {
      CanonicalTreeParser newTreeIter = new CanonicalTreeParser();
      newTreeIter.reset(reader, commit.getTree());

      DiffCommand diffCommand;
      if (parentCount == 0) {
        diffCommand =
            git.diff()
                .setOldTree(new EmptyTreeIterator())
                .setNewTree(newTreeIter)
                .setShowNameAndStatusOnly(true);
      } else {
        CanonicalTreeParser oldTreeIter = new CanonicalTreeParser();
        oldTreeIter.reset(reader, commit.getParent(0).getTree());
        diffCommand =
            git.diff()
                .setOldTree(oldTreeIter)
                .setNewTree(newTreeIter)
                .setShowNameAndStatusOnly(true);
      }
      if (!scopePath.isEmpty()) {
        diffCommand.setPathFilter(PathFilter.create(scopePath));
      }
      List<DiffEntry> entries = diffCommand.call();
      // Reuses this method's already-open reader instead of `new RenameDetector(repository)`,
      // which would open (and, worse, leak — compute() only closes its own internal copy) a
      // second one per commit per pool thread.
      RenameDetector renameDetector =
          new RenameDetector(reader, repository.getConfig().get(DiffConfig.KEY));
      renameDetector.addAll(entries);
      return renameDetector.compute();
    }
  }

  private TypeHierarchyIndex.FileFacts blobFacts(Repository repository, RevTree tree, String path)
      throws IOException {
    try (TreeWalk treeWalk = TreeWalk.forPath(repository, path, tree)) {
      if (treeWalk == null) {
        return null;
      }
      return blobIndex.factsFor(treeWalk.getObjectReader(), treeWalk.getObjectId(0), path);
    }
  }
}
