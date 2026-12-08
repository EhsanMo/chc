package chc.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevCommit;

/**
 * Builds a throwaway git repo under a temp directory with hand-authored
 * commits, for tests that need real commit history (the atomic
 * change differ, the history extractor) instead of mocking JGit.
 *
 * <p>This is test-only tooling. It writes and commits into its own scratch
 * repo — it never touches the read-only target-repo invariant that governs
 * the production code under {@code src/main}.
 *
 * <p>Usage:
 *
 * <pre>{@code
 * try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
 *   repo.writeFile("src/main/java/a/A.java", "package a; class A {}")
 *       .commit("add A");
 *   repo.writeFile("src/main/java/a/A.java", "package a; class A { void m() {} }")
 *       .commit("add A.m()");
 *   List<RevCommit> log = repo.commits();
 *   Path checkout = repo.workingDir();
 * }
 * }</pre>
 */
public final class FixtureRepoBuilder implements AutoCloseable {

  private static final PersonIdent DEFAULT_AUTHOR =
      new PersonIdent(
          "Fixture Author",
          "fixture@chc.test",
          Instant.parse("2020-01-01T00:00:00Z"),
          ZoneOffset.UTC);

  private final Path workingDir;
  private final Git git;
  private Instant nextWhen = DEFAULT_AUTHOR.getWhenAsInstant();

  private FixtureRepoBuilder(Path workingDir, Git git) {
    this.workingDir = workingDir;
    this.git = git;
  }

  /** Creates a new temp directory and runs {@code git init} in it. */
  public static FixtureRepoBuilder create() throws IOException, GitAPIException {
    Path dir = Files.createTempDirectory("chc-fixture-");
    Git git = Git.init().setDirectory(dir.toFile()).setInitialBranch("main").call();
    return new FixtureRepoBuilder(dir, git);
  }

  /** Writes (creating or overwriting) a file relative to the repo root. Not staged yet. */
  public FixtureRepoBuilder writeFile(String relativePath, String content) {
    try {
      Path target = workingDir.resolve(relativePath);
      Files.createDirectories(target.getParent());
      Files.writeString(target, content, StandardCharsets.UTF_8);
      return this;
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to write fixture file " + relativePath, e);
    }
  }

  /** Deletes a tracked file relative to the repo root. Not staged yet. */
  public FixtureRepoBuilder deleteFile(String relativePath) {
    try {
      Files.delete(workingDir.resolve(relativePath));
      return this;
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to delete fixture file " + relativePath, e);
    }
  }

  /**
   * Stages every pending change (adds, modifications, deletions) and commits it with a
   * deterministic author/committer identity, one second after the previous commit.
   */
  public RevCommit commit(String message) throws GitAPIException {
    RevCommit result = commit(message, nextWhen);
    nextWhen = nextWhen.plusSeconds(1);
    return result;
  }

  /**
   * Stages every pending change and commits it at an explicit timestamp — for tests that need
   * to cross a filter boundary (e.g. {@code FirstYearFilter}'s one-year anchor window, which
   * every plain {@link #commit(String)} call deliberately stays inside of). Subsequent
   * {@link #commit(String)} calls resume auto-incrementing one second past {@code when}.
   */
  public RevCommit commit(String message, Instant when) throws GitAPIException {
    return commit(message, when, DEFAULT_AUTHOR.getName(), DEFAULT_AUTHOR.getEmailAddress());
  }

  /**
   * Stages every pending change and commits it as a named author — for tests that need two
   * different people in one history (e.g. {@code chc.explain}'s planned / deferred / surprise
   * split, which is a statement about <em>who</em> followed up, not just when).
   */
  public RevCommit commit(String message, Instant when, String authorName, String authorEmail)
      throws GitAPIException {
    // JGit has no single "add -A": stage new/modified files, then stage deletions
    // of already-tracked paths, matching `git add -A` semantics.
    git.add().addFilepattern(".").call();
    git.add().addFilepattern(".").setUpdate(true).call();

    PersonIdent ident = new PersonIdent(authorName, authorEmail, when, ZoneOffset.UTC);
    nextWhen = when.plusSeconds(1);

    return git.commit().setMessage(message).setAuthor(ident).setCommitter(ident).call();
  }

  /** The checked-out working directory of this fixture repo. */
  public Path workingDir() {
    return workingDir;
  }

  /** The underlying JGit handle, for tests that need lower-level access. */
  public Git git() {
    return git;
  }

  /** Commit history, oldest first. */
  public List<RevCommit> commits() throws GitAPIException {
    List<RevCommit> log = new ArrayList<>();
    git.log().call().forEach(log::add);
    log.sort(Comparator.comparingInt(RevCommit::getCommitTime));
    return log;
  }

  /** Closes the JGit handle and recursively deletes the temp repo. */
  @Override
  public void close() throws IOException {
    git.close();
    if (Files.exists(workingDir)) {
      try (var walk = Files.walk(workingDir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(FixtureRepoBuilder::deleteQuietly);
      }
    }
  }

  private static void deleteQuietly(Path path) {
    try {
      Files.delete(path);
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to clean up fixture path " + path, e);
    }
  }
}
