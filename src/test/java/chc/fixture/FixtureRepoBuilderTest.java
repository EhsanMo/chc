package chc.fixture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.junit.jupiter.api.Test;

/**
 * Exercises the fixture builder itself: the differ tests depend on it producing a
 * real, readable commit history, not just a checked-out working directory.
 */
class FixtureRepoBuilderTest {

  @Test
  void recordsCommitsInChronologicalOrderAndSurvivesDeletion() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/a/A.java", "package a;\nclass A {}\n").commit("add A");
      repo.writeFile("src/main/java/a/A.java", "package a;\nclass A { void m() {} }\n")
          .commit("add A.m()");
      repo.deleteFile("src/main/java/a/A.java").commit("remove A");

      var commits = repo.commits();

      assertThat(commits).hasSize(3);
      assertThat(commits.get(0).getShortMessage()).isEqualTo("add A");
      assertThat(commits.get(1).getShortMessage()).isEqualTo("add A.m()");
      assertThat(commits.get(2).getShortMessage()).isEqualTo("remove A");
      assertThat(Files.exists(repo.workingDir().resolve("src/main/java/a/A.java"))).isFalse();
    }
  }

  @Test
  void reReadsHistoricalRevisionsReadOnlyViaTreeWalk() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/a/A.java", "package a;\nclass A {}\n").commit("add A");
      RevCommit second =
          repo.writeFile("src/main/java/a/A.java", "package a;\nclass A { void m() {} }\n")
              .commit("add A.m()");

      var commits = repo.commits();
      String firstRevisionContent = readFileAt(repo, commits.get(0).getId(), "src/main/java/a/A.java");
      String secondRevisionContent = readFileAt(repo, second.getId(), "src/main/java/a/A.java");

      assertThat(firstRevisionContent).doesNotContain("void m()");
      assertThat(secondRevisionContent).contains("void m()");
    }
  }

  @Test
  void commitAtBackdatesWithoutDisturbingTheAutoIncrementSequence() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant farFuture = Instant.parse("2030-06-15T00:00:00Z");
      repo.writeFile("src/main/java/a/A.java", "package a;\nclass A {}\n").commit("add A");
      repo.writeFile("src/main/java/a/A.java", "package a;\nclass A { void m() {} }\n")
          .commit("add A.m()", farFuture);
      repo.deleteFile("src/main/java/a/A.java").commit("remove A");

      var commits = repo.commits();

      assertThat(commits).hasSize(3);
      assertThat(commits.get(1).getAuthorIdent().getWhenAsInstant()).isEqualTo(farFuture);
      assertThat(commits.get(2).getAuthorIdent().getWhenAsInstant()).isAfter(farFuture);
    }
  }

  /** Mirrors the read-only access pattern (`git show <sha>:<path>`) production code will use. */
  private static String readFileAt(FixtureRepoBuilder repo, ObjectId commitId, String path)
      throws IOException {
    try (var revWalk = new org.eclipse.jgit.revwalk.RevWalk(repo.git().getRepository())) {
      RevCommit commit = revWalk.parseCommit(commitId);
      RevTree tree = commit.getTree();
      try (TreeWalk treeWalk = new TreeWalk(repo.git().getRepository())) {
        treeWalk.addTree(tree);
        treeWalk.setRecursive(true);
        treeWalk.setFilter(org.eclipse.jgit.treewalk.filter.PathFilter.create(path));
        if (!treeWalk.next()) {
          throw new IllegalStateException("Path not found at " + commitId.name() + ": " + path);
        }
        ObjectId blobId = treeWalk.getObjectId(0);
        ObjectLoader loader = repo.git().getRepository().open(blobId);
        return new String(loader.getBytes(), java.nio.charset.StandardCharsets.UTF_8);
      }
    }
  }
}
