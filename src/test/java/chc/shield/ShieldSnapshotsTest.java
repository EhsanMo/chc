package chc.shield;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShieldSnapshotsTest {

  private static final String TARGET =
      "package pkg;\npublic interface MediaPlayer { void play(); }\n";

  private static String legacy(String name) {
    return "package pkg;\n"
        + "public class " + name + " {\n"
        + "  void playLegacy() {}\n"
        + "  void stopLegacy() {}\n"
        + "  void pauseLegacy() {}\n"
        + "  void seekLegacy(int to) {}\n"
        + "}\n";
  }

  private static String adapter(String adaptee) {
    return "package pkg;\n"
        + "public class MediaAdapter implements MediaPlayer {\n"
        + "  private " + adaptee + " legacy;\n"
        + "  public void play() { legacy.playLegacy(); }\n"
        + "}\n";
  }

  @Test
  void writesChainTablePerSnapshotExcludingTestCodeAndCountsRenames(@TempDir Path out, @TempDir Path work)
      throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/MediaPlayer.java", TARGET)
          .writeFile("src/main/java/pkg/LegacyPlayer.java", legacy("LegacyPlayer"))
          .writeFile("src/main/java/pkg/MediaAdapter.java", adapter("LegacyPlayer"))
          // same shape in test code: the detector's production filter must leave it out
          .writeFile("src/test/java/pkg/TestAdapter.java", adapter("LegacyPlayer").replace("MediaAdapter", "TestAdapter"))
          .commit("2020", Instant.parse("2020-02-01T00:00:00Z"));
      repo.deleteFile("src/main/java/pkg/LegacyPlayer.java")
          .writeFile("src/main/java/pkg/OldPlayer.java", legacy("OldPlayer"))
          .writeFile("src/main/java/pkg/MediaAdapter.java", adapter("OldPlayer"))
          .commit("2021", Instant.parse("2021-02-01T00:00:00Z"));
      RevCommit head =
          repo.writeFile("src/main/java/pkg/Extra.java", "package pkg;\npublic class Extra {}\n")
              .commit("2021b", Instant.parse("2021-05-01T00:00:00Z"));

      new ShieldSnapshots(3, work).run("fixture", repo.workingDir(), head.getId().name(), out);

      List<String> chains = Files.readAllLines(out.resolve("fixture.chains.tsv"));
      assertThat(chains).hasSize(1 + 3); // header + one ADAPTER chain in each of 3 snapshots
      assertThat(chains.get(1)).contains("ADAPTER", "pkg.MediaAdapter", "pkg.LegacyPlayer")
          .endsWith("true\tfalse"); // main_code, not external-only
      assertThat(chains.get(2)).contains("pkg.MediaAdapter", "pkg.OldPlayer");
      assertThat(chains).noneMatch(l -> l.contains("TestAdapter"));

      List<String> snaps = Files.readAllLines(out.resolve("fixture.snapshots.tsv"));
      assertThat(snaps).hasSize(4);
      assertThat(snaps.get(1).split("\t")[2]).isEqualTo("YEAR");
      assertThat(snaps.get(3).split("\t")[2]).isEqualTo("HEAD");

      List<String> renames = Files.readAllLines(out.resolve("fixture.renames.tsv"));
      assertThat(renames).hasSize(2);
      assertThat(renames.get(1))
          .contains("pkg.LegacyPlayer", "inner", "src/main/java/pkg/LegacyPlayer.java", "src/main/java/pkg/OldPlayer.java")
          .endsWith("true"); // a chain with the renamed server continues at the new path
      assertThat(Files.readAllLines(out.resolve("fixture.roleholders.tsv")))
          .anyMatch(l -> l.contains("pkg.MediaAdapter") && l.endsWith("ADAPTER"));
      assertThat(Files.list(work).count()).isZero();
    }
  }

  @Test
  void findsRenamesEvenWhenMoreThanJGitsDefaultRenameLimitOfFilesChanged(
      @TempDir Path out, @TempDir Path work) throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/MediaPlayer.java", TARGET)
          .writeFile("src/main/java/pkg/LegacyPlayer.java", legacy("LegacyPlayer"))
          .writeFile("src/main/java/pkg/MediaAdapter.java", adapter("LegacyPlayer"));
      for (int i = 0; i < 410; i++) {
        repo.writeFile("src/main/java/old/Filler" + i + ".java", filler("old", i));
      }
      repo.commit("2020", Instant.parse("2020-02-01T00:00:00Z"));
      repo.deleteFile("src/main/java/pkg/LegacyPlayer.java")
          .writeFile("src/main/java/pkg/OldPlayer.java", legacy("OldPlayer"))
          .writeFile("src/main/java/pkg/MediaAdapter.java", adapter("OldPlayer"));
      for (int i = 0; i < 410; i++) {
        repo.deleteFile("src/main/java/old/Filler" + i + ".java");
        repo.writeFile("src/main/java/neu/Other" + i + ".java", filler("neu", i + 1000));
      }
      RevCommit head = repo.commit("2021", Instant.parse("2021-02-01T00:00:00Z"));

      new ShieldSnapshots(3, work).run("fixture", repo.workingDir(), head.getId().name(), out);

      List<String> renames = Files.readAllLines(out.resolve("fixture.renames.tsv"));
      assertThat(renames).hasSize(2);
      assertThat(renames.get(1)).contains("pkg.LegacyPlayer", "OldPlayer.java");
    }
  }

  private static String filler(String pkg, int i) {
    StringBuilder b = new StringBuilder("package " + pkg + ";\npublic class ");
    b.append(pkg.equals("old") ? "Filler" : "Other").append(i % 1000).append(" {\n");
    for (int m = 0; m < 6; m++) {
      b.append("  int v").append(m).append(" = ").append(i * 31 + m * 7).append(";\n");
    }
    return b.append("}\n").toString();
  }

  @Test
  void topLevelPathsSeeSecondTopLevelTypesAndPreferMainCodeOnDuplicates(@TempDir Path root)
      throws Exception {
    Files.createDirectories(root.resolve("src/main/java/pkg"));
    Files.createDirectories(root.resolve("android/src/pkg"));
    Files.writeString(
        root.resolve("src/main/java/pkg/Interner.java"),
        "package pkg;\npublic interface Interner {}\nfinal class WeakInterner {}\n");
    Files.writeString(
        root.resolve("android/src/pkg/Interner.java"), "package pkg;\npublic interface Interner {}\n");

    java.util.Map<String, String> paths = ChainExtractor.topLevelPaths(root);

    assertThat(paths.get("pkg.WeakInterner")).isEqualTo("src/main/java/pkg/Interner.java");
    assertThat(paths.get("pkg.Interner")).isEqualTo("src/main/java/pkg/Interner.java");
  }
}
