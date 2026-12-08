package chc.exittest;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import chc.score.AnalysisReport;
import chc.score.RepoScorer;
import chc.structure.PairKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CoChangeWindowTest {

  private static final PairKey CLIENT_SERVER = new PairKey("pkg.Client", "pkg.Server");

  /** Two gated Server commits, each its own co-change, at known exact instants. */
  private record Fixture(AnalysisReport report, Instant c1, Instant c2) {}

  private static Fixture twoCoChangesAcrossTime(FixtureRepoBuilder repo) throws Exception {
    Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
    Instant c1 = bootstrap.plus(Duration.ofDays(400));
    Instant c2 = c1.plus(Duration.ofDays(10));
    repo.writeFile(
            "src/main/java/pkg/Server.java",
            "package pkg;\npublic class Server { public void process() {} }\n")
        .writeFile(
            "src/main/java/pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server;
              public void run() { server.process(); }
            }
            """)
        .commit("bootstrap", bootstrap);
    repo.writeFile(
            "src/main/java/pkg/Server.java",
            "package pkg;\npublic class Server { public void process() {} public void shutdown() {} }\n")
        .writeFile(
            "src/main/java/pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server;
              public void run() { server.process(); }
              public void stop() { server.shutdown(); }
            }
            """)
        .commit("c1: first co-change", c1);
    repo.writeFile(
            "src/main/java/pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void process() {}
              public void shutdown() {}
              public void reset() {}
            }
            """)
        .writeFile(
            "src/main/java/pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server;
              public void run() { server.process(); }
              public void stop() { server.shutdown(); }
              public void restart() { server.reset(); }
            }
            """)
        .commit("c2: second co-change", c2);
    return new Fixture(new RepoScorer().analyze(repo.workingDir()), c1, c2);
  }

  @Test
  void unboundedCountsBothCoChanges() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Fixture f = twoCoChangesAcrossTime(repo);

      assertThat(CoChangeWindow.coChangeCounts(f.report(), null, null).get(CLIENT_SERVER))
          .isEqualTo(2);
    }
  }

  @Test
  void upperBoundIsExclusiveAtTheBoundaryCommitsOwnInstant() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Fixture f = twoCoChangesAcrossTime(repo);

      // [null, c1): c1's own commit sits exactly at the bound, so it must not count — no
      // gated commit at all remains, so the pair has no entry.
      Map<PairKey, Integer> beforeC1 = CoChangeWindow.coChangeCounts(f.report(), null, f.c1());
      assertThat(beforeC1).doesNotContainKey(CLIENT_SERVER);

      // One millisecond later, c1 is included.
      Map<PairKey, Integer> throughC1 =
          CoChangeWindow.coChangeCounts(f.report(), null, f.c1().plusMillis(1));
      assertThat(throughC1.get(CLIENT_SERVER)).isEqualTo(1);
    }
  }

  @Test
  void lowerBoundIsInclusiveAtTheBoundaryCommitsOwnInstant() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Fixture f = twoCoChangesAcrossTime(repo);

      // [c1, end): c1 sits exactly at the bound and must count, alongside c2.
      assertThat(CoChangeWindow.coChangeCounts(f.report(), f.c1(), null).get(CLIENT_SERVER))
          .isEqualTo(2);
      // [c2, end): only c2's own commit is at or after this bound.
      assertThat(CoChangeWindow.coChangeCounts(f.report(), f.c2(), null).get(CLIENT_SERVER))
          .isEqualTo(1);
    }
  }

  @Test
  void aTwoSidedWindowIsAdditiveAcrossItsSplitPoint() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Fixture f = twoCoChangesAcrossTime(repo);

      int before = CoChangeWindow.coChangeCounts(f.report(), null, f.c2()).getOrDefault(CLIENT_SERVER, 0);
      int fromOnward = CoChangeWindow.coChangeCounts(f.report(), f.c2(), null).getOrDefault(CLIENT_SERVER, 0);
      int unbounded = CoChangeWindow.coChangeCounts(f.report(), null, null).get(CLIENT_SERVER);

      assertThat(before).isEqualTo(1); // c1 only
      assertThat(fromOnward).isEqualTo(1); // c2 only
      assertThat(unbounded).isEqualTo(before + fromOnward);
    }
  }

  @Test
  void aWindowAfterAllHistoryIsEmpty() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Fixture f = twoCoChangesAcrossTime(repo);
      Instant farFuture = Instant.parse("2020-01-01T00:00:00Z").plus(Duration.ofDays(5000));

      Map<PairKey, Integer> counts = CoChangeWindow.coChangeCounts(f.report(), farFuture, null);

      assertThat(counts).isEmpty();
    }
  }
  @Test
  void pairKeyedCountsMatchTheReportKeyedCountsAndNeedNoHeadEntry() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Fixture f = twoCoChangesAcrossTime(repo);
      var survivors = f.report().historySummary().survivors();

      // Same numbers as the HEAD-keyed recipe on a pair HEAD has.
      assertThat(CoChangeWindow.coChangeCounts(java.util.List.of(CLIENT_SERVER), survivors, null, null))
          .isEqualTo(CoChangeWindow.coChangeCounts(f.report(), null, null));
      assertThat(
              CoChangeWindow.coChangeCounts(
                  java.util.List.of(CLIENT_SERVER), survivors, f.c2(), null))
          .containsEntry(CLIENT_SERVER, 1);
      // A pair HEAD's graph never had is still counted: the reverse direction co-changed too.
      PairKey reverse = new PairKey("pkg.Server", "pkg.Client");
      assertThat(CoChangeWindow.coChangeCounts(java.util.List.of(reverse), survivors, null, null))
          .containsEntry(reverse, 2);
    }
  }
}
