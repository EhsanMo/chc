package chc.exittest;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;

class GitTreeSnapshotTest {

  @Test
  void writesOnlyJavaFilesAsOfTheGivenCommit_notLaterOrEarlierState() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/A.java", "package pkg;\npublic class A {}\n")
          .writeFile("README.md", "not java")
          .commit("bootstrap");
      RevCommit first = repo.commits().get(0);
      repo.writeFile(
              "src/main/java/pkg/A.java",
              "package pkg;\npublic class A { public void m() {} }\n")
          .writeFile("src/main/java/pkg/B.java", "package pkg;\npublic class B {}\n")
          .commit("add B and A.m()");

      Path dest = Files.createTempDirectory("chc-snapshot-test-");
      try {
        Path written = GitTreeSnapshot.writeJavaFiles(repo.workingDir(), first.getName(), dest);

        assertThat(written).isEqualTo(dest);
        assertThat(dest.resolve("README.md")).doesNotExist();
        assertThat(dest.resolve("src/main/java/pkg/B.java")).doesNotExist();
        Path a = dest.resolve("src/main/java/pkg/A.java");
        assertThat(a).exists();
        assertThat(Files.readString(a)).doesNotContain("void m()");
      } finally {
        try (var walk = Files.walk(dest)) {
          walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
      }
    }
  }

  @Test
  void rejectsAnUnresolvableSha() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/A.java", "package pkg;\npublic class A {}\n")
          .commit("bootstrap");
      Path dest = Files.createTempDirectory("chc-snapshot-test-");
      try {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> GitTreeSnapshot.writeJavaFiles(repo.workingDir(), "deadbeef", dest))
            .isInstanceOf(java.io.IOException.class);
      } finally {
        Files.deleteIfExists(dest);
      }
    }
  }
}
