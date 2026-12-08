package chc.changes;

import static org.assertj.core.api.Assertions.assertThat;

import chc.changes.DispatchResolver.Side;
import chc.fixture.FixtureRepoBuilder;
import java.util.List;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;

/**
 * The index is the reason whole-repo analysis is tractable: a {@link Side} for any commit's tree
 * is assembled from per-blob facts, and a blob is parsed at most once per run no matter how many
 * commits' trees contain it. Only blobs that actually changed between two trees cost a parse.
 */
final class TypeHierarchyIndexTest {

  @Test
  void unchangedBlobsAreParsedOnce_acrossTwoTrees() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/C.java", "package pkg;\nclass C {\n  void foo() {\n  }\n}\n")
          .writeFile("src/main/java/pkg/D.java", "package pkg;\nclass D extends C {\n}\n")
          .writeFile("src/main/java/pkg/E.java", "package pkg;\nclass E extends D {\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/D.java",
              "package pkg;\nclass D extends C {\n  @Override\n  void foo() {\n  }\n}\n")
          .commit("D overrides foo");
      List<RevCommit> commits = repo.commits();

      TypeHierarchyIndex index = new TypeHierarchyIndex();
      Side oldSide = index.sideOf(repo.git().getRepository(), commits.get(0).getTree(), "");
      Side newSide = index.sideOf(repo.git().getRepository(), commits.get(1).getTree(), "");

      // 3 blobs in the first tree + only the one D that changed in the second.
      assertThat(index.parsedBlobCount()).isEqualTo(4);
      assertThat(oldSide.typesByFqn()).containsKeys("pkg.C", "pkg.D", "pkg.E");
      assertThat(newSide.directSuperclassFqn())
          .containsEntry("pkg.D", "pkg.C")
          .containsEntry("pkg.E", "pkg.D");
      assertThat(newSide.typesByFqn().get("pkg.D").methods())
          .containsKey(new MethodSignature("foo", List.of()));
    }
  }

  @Test
  void scopePathRestrictsTheTree() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("in/pkg/A.java", "package pkg;\nclass A {\n}\n")
          .writeFile("out/pkg/B.java", "package pkg;\nclass B {\n}\n")
          .writeFile("out/README.md", "not java")
          .commit("baseline");
      RevCommit head = repo.commits().get(0);

      TypeHierarchyIndex index = new TypeHierarchyIndex();
      Side side = index.sideOf(repo.git().getRepository(), head.getTree(), "in");

      assertThat(side.typesByFqn()).containsOnlyKeys("pkg.A");
      assertThat(index.parsedBlobCount()).isEqualTo(1);
    }
  }
}
