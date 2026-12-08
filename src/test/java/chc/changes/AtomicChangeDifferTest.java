package chc.changes;

import static org.assertj.core.api.Assertions.assertThat;

import chc.changes.AtomicChange.AddClass;
import chc.changes.AtomicChange.AddField;
import chc.changes.AtomicChange.AddInstanceInit;
import chc.changes.AtomicChange.AddMethod;
import chc.changes.AtomicChange.AddStaticInit;
import chc.changes.AtomicChange.ChangeFieldInit;
import chc.changes.AtomicChange.ChangeInstanceInit;
import chc.changes.AtomicChange.ChangeMethod;
import chc.changes.AtomicChange.ChangeStaticFieldInit;
import chc.changes.AtomicChange.ChangeStaticInit;
import chc.changes.AtomicChange.DeleteClass;
import chc.changes.AtomicChange.DeleteField;
import chc.changes.AtomicChange.DeleteInstanceInit;
import chc.changes.AtomicChange.DeleteMethod;
import chc.changes.AtomicChange.DeleteStaticInit;
import chc.changes.AtomicChange.LookupChange;
import chc.fixture.FixtureRepoBuilder;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * One hand-authored two-commit fixture per Chianti atomic-change category,
 * plus the invariant that adding a non-empty method co-emits AM+CM, and one LC scenario (Chianti
 * Fig. 1: an unrelated class's unchanged inherited call retargets when a sibling gains an
 * override).
 */
final class AtomicChangeDifferTest {

  private static final MethodSignature NO_ARGS_FOO = new MethodSignature("foo", List.of());

  private List<AtomicChange> diffSecondCommit(FixtureRepoBuilder repo) throws Exception {
    List<Transaction> transactions = new HistoryExtractor().extract(repo.workingDir());
    Transaction changeCommit = transactions.get(transactions.size() - 1);
    return new AtomicChangeDiffer().diff(repo.workingDir(), changeCommit);
  }

  @Test
  void addClass() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("README.md", "baseline").commit("baseline");
      repo.writeFile("src/main/java/pkg/Widget.java", "package pkg;\nclass Widget {\n}\n")
          .commit("add Widget");

      assertThat(diffSecondCommit(repo)).containsExactly(new AddClass("pkg.Widget"));
    }
  }

  @Test
  void deleteClass() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/Doomed.java", "package pkg;\nclass Doomed {\n}\n")
          .commit("baseline");
      repo.deleteFile("src/main/java/pkg/Doomed.java").commit("delete Doomed");

      assertThat(diffSecondCommit(repo)).containsExactly(new DeleteClass("pkg.Doomed"));
    }
  }

  @Test
  void addMethodCoEmitsChangeMethod_D2Invariant() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  void existing() {\n  }\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  void existing() {\n  }\n\n"
                  + "  void added() {\n    int x = 1;\n  }\n}\n")
          .commit("add method");

      MethodSignature added = new MethodSignature("added", List.of());
      AddMethod am = new AddMethod("pkg.Container", added);
      ChangeMethod cm = new ChangeMethod("pkg.Container", added, true);
      List<AtomicChange> changes = diffSecondCommit(repo);

      assertThat(changes).containsExactlyInAnyOrder(am, cm);
      assertThat(changes.indexOf(am))
          .as("AM must precede CM")
          .isLessThan(changes.indexOf(cm));
    }
  }

  @Test
  void d2_addingWholeNewClassAlsoDecomposesIntoAmAndCmForItsMethod() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("README.md", "baseline").commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Fresh.java",
              "package pkg;\nclass Fresh {\n  void m() {\n    int x = 1;\n  }\n}\n")
          .commit("add Fresh");

      MethodSignature m = new MethodSignature("m", List.of());
      AddMethod am = new AddMethod("pkg.Fresh", m);
      ChangeMethod cm = new ChangeMethod("pkg.Fresh", m, true);
      List<AtomicChange> changes = diffSecondCommit(repo);

      assertThat(changes).containsExactlyInAnyOrder(new AddClass("pkg.Fresh"), am, cm);
      assertThat(changes.indexOf(am))
          .as("AM must precede CM")
          .isLessThan(changes.indexOf(cm));
    }
  }

  @Test
  void deleteMethod() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  void removed() {\n  }\n}\n")
          .commit("baseline");
      repo.writeFile("src/main/java/pkg/Container.java", "package pkg;\nclass Container {\n}\n")
          .commit("delete method");

      assertThat(diffSecondCommit(repo))
          .containsExactly(new DeleteMethod("pkg.Container", new MethodSignature("removed", List.of())));
    }
  }

  @Test
  void changeMethod() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  void tweak() {\n    int x = 1;\n  }\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  void tweak() {\n    int x = 2;\n  }\n}\n")
          .commit("change body");

      assertThat(diffSecondCommit(repo))
          .containsExactly(
              new ChangeMethod("pkg.Container", new MethodSignature("tweak", List.of()), false));
    }
  }

  @Test
  void addField() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/Container.java", "package pkg;\nclass Container {\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  private int count;\n}\n")
          .commit("add field");

      assertThat(diffSecondCommit(repo)).containsExactly(new AddField("pkg.Container", "count"));
    }
  }

  @Test
  void deleteField() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  private int count;\n}\n")
          .commit("baseline");
      repo.writeFile("src/main/java/pkg/Container.java", "package pkg;\nclass Container {\n}\n")
          .commit("delete field");

      assertThat(diffSecondCommit(repo)).containsExactly(new DeleteField("pkg.Container", "count"));
    }
  }

  @Test
  void changeInstanceFieldInitializer() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  private int count = 1;\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  private int count = 2;\n}\n")
          .commit("change init");

      assertThat(diffSecondCommit(repo))
          .containsExactly(new ChangeFieldInit("pkg.Container", "count"));
    }
  }

  @Test
  void changeStaticFieldInitializer() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  static int count = 1;\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  static int count = 2;\n}\n")
          .commit("change init");

      assertThat(diffSecondCommit(repo))
          .containsExactly(new ChangeStaticFieldInit("pkg.Container", "count"));
    }
  }

  @Test
  void addInstanceInitializerBlock() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/Container.java", "package pkg;\nclass Container {\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  {\n    int x = 1;\n  }\n}\n")
          .commit("add init block");

      assertThat(diffSecondCommit(repo)).containsExactly(new AddInstanceInit("pkg.Container", 0));
    }
  }

  @Test
  void deleteInstanceInitializerBlock() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  {\n    int x = 1;\n  }\n}\n")
          .commit("baseline");
      repo.writeFile("src/main/java/pkg/Container.java", "package pkg;\nclass Container {\n}\n")
          .commit("delete init block");

      assertThat(diffSecondCommit(repo)).containsExactly(new DeleteInstanceInit("pkg.Container", 0));
    }
  }

  @Test
  void changeInstanceInitializerBlock() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  {\n    int x = 1;\n  }\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  {\n    int x = 2;\n  }\n}\n")
          .commit("change init block");

      assertThat(diffSecondCommit(repo)).containsExactly(new ChangeInstanceInit("pkg.Container", 0));
    }
  }

  @Test
  void addStaticInitializerBlock() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/Container.java", "package pkg;\nclass Container {\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  static {\n    int x = 1;\n  }\n}\n")
          .commit("add static init block");

      assertThat(diffSecondCommit(repo)).containsExactly(new AddStaticInit("pkg.Container", 0));
    }
  }

  @Test
  void deleteStaticInitializerBlock() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  static {\n    int x = 1;\n  }\n}\n")
          .commit("baseline");
      repo.writeFile("src/main/java/pkg/Container.java", "package pkg;\nclass Container {\n}\n")
          .commit("delete static init block");

      assertThat(diffSecondCommit(repo)).containsExactly(new DeleteStaticInit("pkg.Container", 0));
    }
  }

  @Test
  void changeStaticInitializerBlock() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  static {\n    int x = 1;\n  }\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/Container.java",
              "package pkg;\nclass Container {\n  static {\n    int x = 2;\n  }\n}\n")
          .commit("change static init block");

      assertThat(diffSecondCommit(repo)).containsExactly(new ChangeStaticInit("pkg.Container", 0));
    }
  }

  /**
   * Chianti Fig. 1: {@code E extends D extends C}, {@code D} does not override {@code foo()}
   * (inherited from {@code C}). {@code D} gains an override — {@code E.java} is never touched by
   * this commit, yet any pre-existing {@code E} instance's {@code foo()} call now retargets from
   * {@code C.foo()} to {@code D.foo()}. Only {@code DispatchResolver}'s whole-checkout view (not
   * a per-file diff) can see this.
   */
  @Test
  void lookupChange_unchangedSubclassRetargetsWhenAncestorGainsOverride() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/C.java", "package pkg;\nclass C {\n  void foo() {\n  }\n}\n")
          .writeFile("src/main/java/pkg/D.java", "package pkg;\nclass D extends C {\n}\n")
          .writeFile("src/main/java/pkg/E.java", "package pkg;\nclass E extends D {\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/D.java",
              "package pkg;\nclass D extends C {\n  @Override\n  void foo() {\n  }\n}\n")
          .commit("D overrides foo");

      List<AtomicChange> changes = diffSecondCommit(repo);
      List<LookupChange> lookupChanges =
          changes.stream()
              .filter(LookupChange.class::isInstance)
              .map(LookupChange.class::cast)
              .toList();

      assertThat(lookupChanges).contains(new LookupChange("pkg.E", "pkg.C", NO_ARGS_FOO));
    }
  }

  /**
   * Same Fig. 1 retargeting as above, plus an unrelated hierarchy ({@code H extends G}, in a
   * different package, untouched by this commit) that DispatchResolver's affected-subgraph
   * scoping must not need to visit to still find the real retargeting, and must not falsely
   * report a change for.
   */
  @Test
  void lookupChange_scopingIgnoresUnrelatedHierarchy() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/C.java", "package pkg;\nclass C {\n  void foo() {\n  }\n}\n")
          .writeFile("src/main/java/pkg/D.java", "package pkg;\nclass D extends C {\n}\n")
          .writeFile("src/main/java/pkg/E.java", "package pkg;\nclass E extends D {\n}\n")
          .writeFile("src/main/java/other/G.java", "package other;\nclass G {\n  void bar() {\n  }\n}\n")
          .writeFile("src/main/java/other/H.java", "package other;\nclass H extends G {\n}\n")
          .commit("baseline");
      repo.writeFile(
              "src/main/java/pkg/D.java",
              "package pkg;\nclass D extends C {\n  @Override\n  void foo() {\n  }\n}\n")
          .commit("D overrides foo");

      List<AtomicChange> changes = diffSecondCommit(repo);
      List<LookupChange> lookupChanges =
          changes.stream()
              .filter(LookupChange.class::isInstance)
              .map(LookupChange.class::cast)
              .toList();

      assertThat(lookupChanges)
          .containsExactlyInAnyOrder(
              new LookupChange("pkg.D", "pkg.C", NO_ARGS_FOO),
              new LookupChange("pkg.E", "pkg.C", NO_ARGS_FOO));
    }
  }
}
