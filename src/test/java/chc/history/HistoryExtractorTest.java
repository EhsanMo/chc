package chc.history;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import java.util.List;
import org.eclipse.jgit.api.MergeCommand;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.Test;

class HistoryExtractorTest {

  private final HistoryExtractor extractor = new HistoryExtractor();

  @Test
  void extractsAddModifyAndDeleteAsOrderedTransactions() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");
      repo.writeFile("pkg/A.java", "package pkg; class A { void m() {} }").commit("modify A");
      repo.deleteFile("pkg/A.java").commit("delete A");

      List<Transaction> transactions = extractor.extract(repo.workingDir());

      assertThat(transactions).hasSize(3);
      assertThat(transactions).extracting(Transaction::message)
          .containsExactly("add A", "modify A", "delete A");

      Transaction add = transactions.get(0);
      assertThat(add.parentCount()).isZero();
      assertThat(add.changedFiles()).containsExactly(new ChangedFile("pkg/A.java", ChangeKind.ADD));
      assertThat(add.entities()).containsExactly("pkg.A");

      Transaction modify = transactions.get(1);
      assertThat(modify.parentCount()).isOne();
      assertThat(modify.changedFiles())
          .containsExactly(new ChangedFile("pkg/A.java", ChangeKind.MODIFY));
      assertThat(modify.entities()).containsExactly("pkg.A");

      Transaction delete = transactions.get(2);
      assertThat(delete.parentCount()).isOne();
      assertThat(delete.changedFiles())
          .containsExactly(new ChangedFile("pkg/A.java", ChangeKind.DELETE));
      assertThat(delete.entities()).containsExactly("pkg.A");
    }
  }

  @Test
  void renamedFileReportsRenameKindWithOldPath() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "pkg/Old.java",
              "package pkg; public class Old {\n"
                  + "  public void a() {}\n  public void b() {}\n  public void c() {}\n}\n")
          .commit("add Old");
      repo.deleteFile("pkg/Old.java");
      repo.writeFile(
          "pkg/New.java",
          "package pkg; public class New {\n"
              + "  public void a() {}\n  public void b() {}\n  public void c() {}\n}\n");
      repo.commit("rename Old to New");

      List<Transaction> transactions = extractor.extract(repo.workingDir());
      Transaction rename = transactions.get(1);

      assertThat(rename.changedFiles())
          .containsExactly(new ChangedFile("pkg/New.java", ChangeKind.RENAME, "pkg/Old.java"));
      assertThat(rename.entities()).containsExactly("pkg.New");
    }
  }

  @Test
  void countsNestedTypesAcrossChangedFilesWithoutExposingThemAsEntities() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "pkg/Outer.java",
              "package pkg; class Outer { static class Inner {} }")
          .commit("add Outer");

      Transaction transaction = extractor.extract(repo.workingDir()).get(0);

      assertThat(transaction.entities()).containsExactly("pkg.Outer");
      assertThat(transaction.nestedTypeCount()).isEqualTo(1);
    }
  }

  @Test
  void scopesDiffAndEntityExtractionToTheAnalysisRoot() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("fs/InScope.java", "package fs; class InScope {}").commit("add InScope");
      repo.writeFile("other/OutOfScope.java", "package other; class OutOfScope {}")
          .commit("add OutOfScope only");
      repo.writeFile("fs/Both.java", "package fs; class Both {}");
      repo.writeFile("other/Mixed.java", "package other; class Mixed {}");
      repo.commit("touch both in-scope and out-of-scope files");

      List<Transaction> transactions = extractor.extract(repo.workingDir().resolve("fs"));

      assertThat(transactions).hasSize(3);
      assertThat(transactions).extracting(Transaction::message)
          .containsExactly(
              "add InScope", "add OutOfScope only", "touch both in-scope and out-of-scope files");

      Transaction inScopeOnly = transactions.get(0);
      assertThat(inScopeOnly.changedFiles())
          .containsExactly(new ChangedFile("fs/InScope.java", ChangeKind.ADD));
      assertThat(inScopeOnly.entities()).containsExactly("fs.InScope");

      Transaction outOfScopeOnly = transactions.get(1);
      assertThat(outOfScopeOnly.changedFiles()).isEmpty();
      assertThat(outOfScopeOnly.entities()).isEmpty();

      Transaction mixed = transactions.get(2);
      assertThat(mixed.changedFiles())
          .containsExactly(new ChangedFile("fs/Both.java", ChangeKind.ADD));
      assertThat(mixed.entities()).containsExactly("fs.Both");
    }
  }

  @Test
  void mergeCommitsAreRecordedWithParentCountButNoComputedDiff() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/A.java", "package pkg; class A {}").commit("add A");

      repo.git().branchCreate().setName("feature").call();
      repo.git().checkout().setName("feature").call();
      repo.writeFile("pkg/B.java", "package pkg; class B {}").commit("add B on feature");

      repo.git().checkout().setName("main").call();
      repo.writeFile("pkg/C.java", "package pkg; class C {}").commit("add C on main");

      ObjectId featureHead = repo.git().getRepository().resolve("feature");
      repo.git()
          .merge()
          .include(featureHead)
          .setFastForward(MergeCommand.FastForwardMode.NO_FF)
          .setCommit(true)
          .call();

      List<Transaction> transactions = extractor.extract(repo.workingDir());

      Transaction merge = transactions.get(transactions.size() - 1);
      assertThat(merge.parentCount()).isEqualTo(2);
      assertThat(merge.changedFiles()).isEmpty();
      assertThat(merge.entities()).isEmpty();

      assertThat(transactions).extracting(Transaction::message)
          .contains("add A", "add B on feature", "add C on main");
    }
  }
}
