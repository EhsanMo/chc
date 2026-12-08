package chc.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chc.fixture.FixtureRepoBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceResolverTest {

  @TempDir Path tmp;

  @Test
  void resolvingAgainReplacesTheCloneWithTheLatestCommit() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("a.txt", "one").commit("first");
      String url = repo.workingDir().toString();

      Path first = SourceResolver.cloneOrFetch(url, tmp);
      assertThat(first.resolve("a.txt")).exists();

      repo.writeFile("b.txt", "two").commit("second");
      Path second = SourceResolver.cloneOrFetch(url, tmp);

      assertThat(second).isEqualTo(first);
      assertThat(second.resolve("b.txt")).exists();
      assertThat(tmp.resolve("sources").resolve(second.getFileName() + ".partial")).doesNotExist();
    }
  }

  @Test
  void httpsGitUrlIsAcceptedAndPlainHttpRejected() {
    SourceResolver.Resolved ok = SourceResolver.parse("https://example.com/org/repo.git");
    assertThat(ok.gitUrl()).isEqualTo("https://example.com/org/repo.git");

    assertThatThrownBy(() -> SourceResolver.parse("http://example.com/org/repo.git"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(SourceResolver.REJECTED);
    assertThatThrownBy(() -> SourceResolver.parse("https://user:pw@example.com/org/repo.git"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> SourceResolver.parse("ftp://example.com/repo.git"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void symbolicLinksInTheCloneAreRemoved() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("a.txt", "one").commit("first");
      Path outside = Files.writeString(tmp.resolve("outside.txt"), "secret");
      Files.createSymbolicLink(repo.workingDir().resolve("link.txt"), outside);
      repo.commit("add link");

      Path clone = SourceResolver.cloneOrFetch(repo.workingDir().toString(), tmp);

      assertThat(clone.resolve("a.txt")).exists();
      assertThat(clone.resolve("link.txt")).doesNotExist();
    }
  }
}
