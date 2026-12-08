package chc.explain;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.util.io.DisabledOutputStream;

/**
 * Read-only JGit access for explain and replay: a commit's author, a file's bytes at a given
 * revision, and the path a type occupies at a revision. Opened once per {@code chc explain} run;
 * nothing here checks out, writes to, or creates a worktree in the target repo.
 *
 * <p>The commands that use author identity read it here on demand.
 */
public final class RepoReader implements AutoCloseable {

  private static final String JAVA_SUFFIX = ".java";

  private final Repository repository;
  private final RevWalk walk;
  private final Map<String, String> pathByShaAndFqn = new LinkedHashMap<>();

  /** A few revisions' path indexes; explain visits revisions roughly in order. */
  private final Map<String, Map<String, List<String>>> javaPathsBySha =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Map<String, List<String>>> eldest) {
          return size() > 8;
        }
      };

  public RepoReader(java.nio.file.Path root) throws IOException {
    this.repository = new FileRepositoryBuilder().findGitDir(root.toFile()).build();
    this.walk = new RevWalk(repository);
  }

  private RevCommit commit(String sha) throws IOException {
    ObjectId id = repository.resolve(sha);
    return id == null ? null : walk.parseCommit(id);
  }

  /** {@code "Name <email>"} of the commit's author, or {@code null} if the sha does not resolve. */
  public String authorOf(String sha) throws IOException {
    RevCommit commit = commit(sha);
    if (commit == null || commit.getAuthorIdent() == null) {
      return null;
    }
    return commit.getAuthorIdent().getName()
        + " <"
        + commit.getAuthorIdent().getEmailAddress()
        + ">";
  }

  /** First-parent sha, or {@code null} for a root commit. */
  public String parentOf(String sha) throws IOException {
    RevCommit commit = commit(sha);
    return commit == null || commit.getParentCount() == 0 ? null : commit.getParent(0).name();
  }

  /** Commit IDs reachable from the given revision, including that revision. */
  public Set<String> ancestorsOf(String sha) throws IOException {
    try (RevWalk ancestry = new RevWalk(repository)) {
      ancestry.setRetainBody(false);
      ancestry.markStart(ancestry.parseCommit(ObjectId.fromString(sha)));
      Set<String> ancestors = new HashSet<>();
      for (RevCommit commit : ancestry) {
        ancestors.add(commit.name());
      }
      return ancestors;
    }
  }

  /** Whether a later commit descends from the seed on any parent path. */
  public boolean descendsFrom(String sha, String seed) throws IOException {
    try (RevWalk ancestry = new RevWalk(repository)) {
      return ancestry.isMergedInto(
          ancestry.parseCommit(ObjectId.fromString(seed)),
          ancestry.parseCommit(ObjectId.fromString(sha)));
    }
  }

  /**
   * The path {@code fqn} occupies at {@code sha}, found by matching the FQN's package-and-name
   * suffix against every {@code .java} path in the tree — the repo's source roots are not assumed.
   * {@code null} if the type has no file at that revision (it may not exist yet, or may live in a
   * differently-named file).
   */
  String pathOf(String sha, String fqn) throws IOException {
    String cacheKey = sha + " " + fqn;
    if (pathByShaAndFqn.containsKey(cacheKey)) {
      return pathByShaAndFqn.get(cacheKey);
    }
    String suffix = fqn.replace('.', '/') + JAVA_SUFFIX;
    String fileName = suffix.substring(suffix.lastIndexOf('/') + 1);
    String found = null;
    for (String path : javaPathsByFileName(sha).getOrDefault(fileName, List.of())) {
      if (path.equals(suffix) || path.endsWith("/" + suffix)) {
        found = path;
        break;
      }
    }
    pathByShaAndFqn.put(cacheKey, found);
    return found;
  }

  /**
   * Every {@code .java} path at {@code sha}, keyed by file name, in tree order. One tree walk per
   * revision: type resolution asks for many FQNs at the same revision, most of them absent.
   */
  private Map<String, List<String>> javaPathsByFileName(String sha) throws IOException {
    Map<String, List<String>> cached = javaPathsBySha.get(sha);
    if (cached != null) {
      return cached;
    }
    Map<String, List<String>> index = new HashMap<>();
    RevCommit commit = commit(sha);
    if (commit != null) {
      try (TreeWalk treeWalk = new TreeWalk(repository)) {
        treeWalk.addTree(commit.getTree());
        treeWalk.setRecursive(true);
        while (treeWalk.next()) {
          String path = treeWalk.getPathString();
          if (path.endsWith(JAVA_SUFFIX)) {
            index.computeIfAbsent(path.substring(path.lastIndexOf('/') + 1), k -> new ArrayList<>()).add(path);
          }
        }
      }
    }
    javaPathsBySha.put(sha, index);
    return index;
  }

  /** UTF-8 contents of {@code path} at {@code sha}, or {@code null} if absent. */
  public String read(String sha, String path) throws IOException {
    RevCommit commit = commit(sha);
    if (commit == null || path == null) {
      return null;
    }
    RevTree tree = commit.getTree();
    try (TreeWalk treeWalk = TreeWalk.forPath(repository, path, tree)) {
      if (treeWalk == null) {
        return null;
      }
      return new String(repository.open(treeWalk.getObjectId(0)).getBytes(), StandardCharsets.UTF_8);
    }
  }

  /**
   * {@link #read}, with comments and string literals blanked ({@link JavaText#code}): the text a
   * name-only match may search without counting a Javadoc line or a log message as a reference.
   */
  String readCode(String sha, String path) throws IOException {
    return JavaText.code(read(sha, path));
  }

  /**
   * The lines {@code sha}'s first-parent diff removed from and added to {@code fqn}'s file, as
   * multiset differences of the two revisions' line lists. A line moved within the file appears on
   * neither side, which is the intended reading of "the diff touches the name": an untouched line
   * is not evidence of a follow-up. Both revisions are compared with comments and literals blanked,
   * so a comment-only edit touches nothing.
   *
   * <p>When the file moved in this very commit, the parent revision is found through git's rename
   * pairing. Without it the parent side was empty and the whole file read as added, so every name
   * in it counted as touched.
   */
  LineDiff diffFor(String sha, String fqn) throws IOException {
    String parent = parentOf(sha);
    String newPath = pathOf(sha, fqn);
    String oldPath = parent == null ? null : pathOf(parent, fqn);
    if (oldPath == null && newPath != null && parent != null) {
      oldPath = renamedFrom(parent, sha, newPath);
    }
    String newText = newPath == null ? null : readCode(sha, newPath);
    String oldText = oldPath == null ? null : readCode(parent, oldPath);
    return lineDiff(parent, oldPath, newPath, oldText, newText, lines(oldText), lines(newText));
  }

  /** Compares the code lines of two file revisions whose paths are already known. */
  public static LineDiff changedCodeLines(
      String parent, String oldPath, String oldSource, String newPath, String newSource) {
    List<String> oldComparable = comparableLines(oldSource);
    List<String> newComparable = comparableLines(newSource);
    return lineDiff(parent, oldPath, newPath, JavaText.code(oldSource), JavaText.code(newSource),
        oldComparable, newComparable);
  }

  private static List<String> comparableLines(String source) {
    return lines(JavaText.withoutComments(source)).stream().map(String::stripTrailing).toList();
  }

  private static LineDiff lineDiff(String parent, String oldPath, String newPath,
      String oldText, String newText, List<String> oldComparable, List<String> newComparable) {
    if (newText == null && oldText == null) {
      return null;
    }
    List<Integer> removedLines = difference(oldComparable, newComparable);
    List<Integer> addedLines = difference(newComparable, oldComparable);
    return new LineDiff(
        select(lines(oldText), removedLines),
        select(lines(newText), addedLines),
        removedLines,
        addedLines,
        parent,
        oldPath,
        newPath);
  }

  /** The parent-side path git's rename detection pairs with {@code newPath}, or {@code null}. */
  private String renamedFrom(String parent, String sha, String newPath) throws IOException {
    RevCommit from = commit(parent);
    RevCommit to = commit(sha);
    if (from == null || to == null) {
      return null;
    }
    try (DiffFormatter formatter = new DiffFormatter(DisabledOutputStream.INSTANCE)) {
      formatter.setRepository(repository);
      formatter.setDetectRenames(true);
      for (DiffEntry entry : formatter.scan(from.getTree(), to.getTree())) {
        if ((entry.getChangeType() == DiffEntry.ChangeType.RENAME
                || entry.getChangeType() == DiffEntry.ChangeType.COPY)
            && entry.getNewPath().equals(newPath)) {
          return entry.getOldPath();
        }
      }
    }
    return null;
  }

  /**
   * Lines a commit removed from a file, and lines it added, with their 1-based line numbers in the
   * parent and the new revision, and where each revision's file is. The numbers let type
   * resolution asks which occurrences on a changed line resolve to the server.
   */
  public record LineDiff(
      List<String> removed,
      List<String> added,
      List<Integer> removedLines,
      List<Integer> addedLines,
      String parentSha,
      String oldPath,
      String newPath) {}

  private static List<String> lines(String text) {
    return text == null ? List.of() : List.of(text.split("\\R", -1));
  }

  /** 1-based numbers of the lines of {@code from} that {@code other} does not have, as a multiset. */
  private static List<Integer> difference(List<String> from, List<String> other) {
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (String line : other) {
      counts.merge(line, 1, Integer::sum);
    }
    List<Integer> result = new ArrayList<>();
    for (int i = 0; i < from.size(); i++) {
      String line = from.get(i);
      Integer remaining = counts.get(line);
      if (remaining != null && remaining > 0) {
        counts.put(line, remaining - 1);
      } else {
        result.add(i + 1);
      }
    }
    return result;
  }

  private static List<String> select(List<String> lines, List<Integer> numbers) {
    List<String> selected = new ArrayList<>(numbers.size());
    numbers.forEach(n -> selected.add(lines.get(n - 1)));
    return selected;
  }

  @Override
  public void close() {
    walk.close();
    repository.close();
  }
}
