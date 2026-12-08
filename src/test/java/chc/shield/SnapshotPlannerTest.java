package chc.shield;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import java.time.Instant;
import java.util.List;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;

class SnapshotPlannerTest {

  private static String cls(String name) {
    return "package p;\npublic class " + name + " {}\n";
  }

  @Test
  void startsAtFirstYearWithEnoughProductionFilesAndAddsTheHead() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/p/A.java", cls("A"))
          .commit("2019", Instant.parse("2019-06-10T00:00:00Z"));
      repo.writeFile("src/main/java/p/B.java", cls("B"))
          .writeFile("src/main/java/p/C.java", cls("C"))
          .writeFile("src/test/java/p/T.java", cls("T"))
          .commit("early 2020", Instant.parse("2020-03-05T00:00:00Z"));
      repo.writeFile("src/main/java/p/D.java", cls("D"))
          .commit("late 2020", Instant.parse("2020-11-05T00:00:00Z"));
      RevCommit y2021 =
          repo.writeFile("src/main/java/p/E.java", cls("E"))
              .commit("2021", Instant.parse("2021-02-01T00:00:00Z"));
      RevCommit head =
          repo.writeFile("src/main/java/p/F.java", cls("F"))
              .commit("2021 later", Instant.parse("2021-09-01T00:00:00Z"));

      List<SnapshotPlanner.Snapshot> plan =
          new SnapshotPlanner(3).plan(repo.workingDir(), head.getId().name());

      // 2019 has 1 file (< 3) and is skipped; 2020 starts at its first commit; the src/test file
      // is not production, so 2020 has exactly 3 files, not 4.
      assertThat(plan).extracting(SnapshotPlanner.Snapshot::kind)
          .containsExactly("YEAR", "YEAR", "HEAD");
      assertThat(plan).extracting(SnapshotPlanner.Snapshot::year).containsExactly(2020, 2021, 2021);
      assertThat(plan.get(0).javaFiles()).isEqualTo(3);
      assertThat(plan.get(0).commitTime()).isEqualTo(Instant.parse("2020-03-05T00:00:00Z"));
      assertThat(plan.get(1).sha()).isEqualTo(y2021.getId().name());
      assertThat(plan.get(2).sha()).isEqualTo(head.getId().name());
    }
  }

  @Test
  void doesNotDuplicateTheHeadWhenItIsAlreadyTheYearSnapshot() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/p/A.java", cls("A"))
          .writeFile("src/main/java/p/B.java", cls("B"))
          .commit("2020", Instant.parse("2020-02-01T00:00:00Z"));
      RevCommit head =
          repo.writeFile("src/main/java/p/C.java", cls("C"))
              .commit("2021", Instant.parse("2021-02-01T00:00:00Z"));

      List<SnapshotPlanner.Snapshot> plan =
          new SnapshotPlanner(2).plan(repo.workingDir(), head.getId().name());

      assertThat(plan).extracting(SnapshotPlanner.Snapshot::kind).containsExactly("YEAR", "YEAR");
      assertThat(plan.get(1).sha()).isEqualTo(head.getId().name());
    }
  }

  @Test
  void aYearWithoutCommitsIsSkippedNotRepeated() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/p/A.java", cls("A"))
          .commit("2018", Instant.parse("2018-02-01T00:00:00Z"));
      RevCommit head =
          repo.writeFile("src/main/java/p/B.java", cls("B"))
              .commit("2021", Instant.parse("2021-02-01T00:00:00Z"));

      List<SnapshotPlanner.Snapshot> plan =
          new SnapshotPlanner(1).plan(repo.workingDir(), head.getId().name());

      assertThat(plan).extracting(SnapshotPlanner.Snapshot::year).containsExactly(2018, 2021);
    }
  }

  @Test
  void startYearIsTheFirstYearAnyCommitReachesTheThresholdNotJustItsJanuaryCommit() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/p/A.java", cls("A"))
          .commit("jan 2020", Instant.parse("2020-01-10T00:00:00Z"));
      repo.writeFile("src/main/java/p/B.java", cls("B"))
          .writeFile("src/main/java/p/C.java", cls("C"))
          .commit("jun 2020 reaches 3", Instant.parse("2020-06-10T00:00:00Z"));
      RevCommit head =
          repo.writeFile("src/main/java/p/D.java", cls("D"))
              .commit("2021", Instant.parse("2021-03-01T00:00:00Z"));

      List<SnapshotPlanner.Snapshot> plan =
          new SnapshotPlanner(3).plan(repo.workingDir(), head.getId().name());

      assertThat(plan).extracting(SnapshotPlanner.Snapshot::year).containsExactly(2020, 2021);
      assertThat(plan.get(0).javaFiles()).isEqualTo(1); // the Jan-1 snapshot is still the snapshot
    }
  }

  @Test
  void aSystemThatNeverReachesTheThresholdGetsOnlyTheHeadSnapshot() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/p/A.java", cls("A"))
          .commit("2019", Instant.parse("2019-02-01T00:00:00Z"));
      RevCommit head =
          repo.writeFile("src/main/java/p/B.java", cls("B"))
              .commit("2021", Instant.parse("2021-02-01T00:00:00Z"));

      List<SnapshotPlanner.Snapshot> plan =
          new SnapshotPlanner(50).plan(repo.workingDir(), head.getId().name());

      assertThat(plan).extracting(SnapshotPlanner.Snapshot::kind).containsExactly("HEAD");
    }
  }

  @Test
  void yearBoundaryIsUtc() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/p/A.java", cls("A"))
          .commit("2020", Instant.parse("2020-12-31T23:59:59Z"));
      RevCommit head =
          repo.writeFile("src/main/java/p/B.java", cls("B"))
              .commit("2021", Instant.parse("2021-01-01T00:00:00Z"));

      List<SnapshotPlanner.Snapshot> plan =
          new SnapshotPlanner(1).plan(repo.workingDir(), head.getId().name());

      assertThat(plan).extracting(SnapshotPlanner.Snapshot::year).containsExactly(2020, 2021);
      assertThat(plan.get(1).sha()).isEqualTo(head.getId().name());
    }
  }
}
