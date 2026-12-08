package chc.changes;

import static org.assertj.core.api.Assertions.assertThat;

import chc.changes.AtomicChange.LookupChange;
import chc.fixture.FixtureRepoBuilder;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * History extraction already parses every blob a commit touches (for its entity FQNs). When the
 * differ shares that {@link TypeHierarchyIndex}, its whole-tree sides cost no parse at all —
 * every blob in every tree was introduced by some walked commit — which is what makes the
 * dispatch stage's CPU on a whole repo a fraction of what it was.
 */
final class SharedBlobParseTest {

  @Test
  void differReusesEveryBlobHistoryParsed() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/C.java", "package pkg;\nclass C {\n  void foo() {\n  }\n}\n")
          .writeFile("src/main/java/pkg/D.java", "package pkg;\nclass D extends C {\n}\n")
          .writeFile("src/main/java/pkg/E.java", "package pkg;\nclass E extends D {\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/D.java",
              "package pkg;\nclass D extends C {\n  @Override\n  void foo() {\n  }\n}\n")
          .commit("D overrides foo");

      TypeHierarchyIndex shared = new TypeHierarchyIndex();
      List<Transaction> transactions = new HistoryExtractor(shared).extract(repo.workingDir());
      assertThat(transactions.get(1).entities()).containsExactly("pkg.D");
      // 3 blobs in the baseline commit + the one D that changed = every distinct blob.
      assertThat(shared.parsedBlobCount()).isEqualTo(4);

      List<AtomicChange> changes =
          new AtomicChangeDiffer(shared).diff(repo.workingDir(), transactions.get(1));

      assertThat(changes).contains(new LookupChange("pkg.E", "pkg.C", new MethodSignature("foo", List.of())));
      assertThat(shared.parsedBlobCount()).as("no blob parsed a second time").isEqualTo(4);
    }
  }

  @Test
  void factsCarryWhatHistoryNeeds() {
    TypeHierarchyIndex.FileFacts facts =
        TypeHierarchyIndex.parse(
            "pkg/Outer.java",
            ("package pkg;\nclass Outer {\n  static class Inner {\n  }\n  enum Mode { A }\n"
                    + "  void m() {\n    class Local {\n    }\n  }\n}\nenum Top { X }\nrecord R() {}\n")
                .getBytes());

    assertThat(facts.topLevelFqns()).containsExactly("pkg.Outer", "pkg.Top", "pkg.R");
    // Inner, Mode and the local class — everything EntityExtractor's findAll(TypeDeclaration)
    // counted beyond the top level.
    assertThat(facts.nestedTypeCount()).isEqualTo(3);
  }
}
