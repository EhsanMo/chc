package chc.changes;

import static org.assertj.core.api.Assertions.assertThat;

import chc.changes.AtomicChange.LookupChange;
import chc.changes.DispatchResolver.Side;
import chc.changes.TypeHierarchyIndex.FileFacts;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * {@link DispatchResolver} works on two {@link Side}s built from per-file {@link FileFacts} —
 * compact, symbol-solver-free facts (FQN, concrete?, {@code extends} name, method signatures)
 * that {@link TypeHierarchyIndex} caches per git blob for the whole run. The {@code extends}
 * clause is resolved structurally: enclosing types, single-type import, same package, on-demand
 * import — JLS §6.4.1 order. Anything else (a JDK or third-party superclass) simply ends the
 * chain, exactly as an unresolvable type did under the old symbol solver.
 */
final class DispatchResolverTest {

  private static final MethodSignature NO_ARGS_FOO = new MethodSignature("foo", List.of());

  private static FileFacts file(String path, String source) {
    return TypeHierarchyIndex.parse(path, source.getBytes(StandardCharsets.UTF_8));
  }

  private static List<LookupChange> lookupChanges(Side oldSide, Side newSide, Set<String> seeds) {
    return DispatchResolver.resolve(oldSide, newSide, seeds).stream()
        .filter(LookupChange.class::isInstance)
        .map(LookupChange.class::cast)
        .toList();
  }

  /**
   * Chianti Fig. 1: {@code E extends D extends C}, {@code D} gains an override of {@code foo()}
   * — {@code E} is untouched but its dispatch target retargets from {@code C.foo()} to {@code
   * D.foo()}. Same-package simple names.
   */
  @Test
  void lookupChangeIsFound_samePackageSimpleNames() {
    String c = "package pkg;\nclass C {\n  void foo() {\n  }\n}\n";
    String e = "package pkg;\nclass E extends D {\n}\n";
    Side oldSide =
        Side.of(
            List.of(
                file("pkg/C.java", c),
                file("pkg/D.java", "package pkg;\nclass D extends C {\n}\n"),
                file("pkg/E.java", e)));
    Side newSide =
        Side.of(
            List.of(
                file("pkg/C.java", c),
                file("pkg/D.java", "package pkg;\nclass D extends C {\n  @Override\n  void foo() {\n  }\n}\n"),
                file("pkg/E.java", e)));

    assertThat(lookupChanges(oldSide, newSide, Set.of("pkg.D")))
        .contains(new LookupChange("pkg.E", "pkg.C", NO_ARGS_FOO));
  }

  @Test
  void extendsResolvesThroughExplicitImport() {
    String c = "package base;\npublic class C {\n  public void foo() {\n  }\n}\n";
    String e = "package other;\nimport mid.D;\nclass E extends D {\n}\n";
    Side oldSide =
        Side.of(
            List.of(
                file("base/C.java", c),
                file("mid/D.java", "package mid;\nimport base.C;\npublic class D extends C {\n}\n"),
                file("other/E.java", e)));
    Side newSide =
        Side.of(
            List.of(
                file("base/C.java", c),
                file(
                    "mid/D.java",
                    "package mid;\nimport base.C;\npublic class D extends C {\n  @Override\n  public void foo() {\n  }\n}\n"),
                file("other/E.java", e)));

    assertThat(lookupChanges(oldSide, newSide, Set.of("mid.D")))
        .contains(new LookupChange("other.E", "base.C", NO_ARGS_FOO));
  }

  @Test
  void extendsResolvesThroughWildcardImportAndQualifiedName() {
    String c = "package base;\npublic class C {\n  public void foo() {\n  }\n}\n";
    // D names its superclass fully qualified; E reaches D through a wildcard import.
    String e = "package other;\nimport mid.*;\nclass E extends D {\n}\n";
    Side oldSide =
        Side.of(
            List.of(
                file("base/C.java", c),
                file("mid/D.java", "package mid;\npublic class D extends base.C {\n}\n"),
                file("other/E.java", e)));
    Side newSide =
        Side.of(
            List.of(
                file("base/C.java", c),
                file(
                    "mid/D.java",
                    "package mid;\npublic class D extends base.C {\n  @Override\n  public void foo() {\n  }\n}\n"),
                file("other/E.java", e)));

    assertThat(lookupChanges(oldSide, newSide, Set.of("mid.D")))
        .contains(new LookupChange("other.E", "base.C", NO_ARGS_FOO));
  }

  @Test
  void extendsResolvesNestedSiblingBySimpleName() {
    String outerOld =
        "package pkg;\nclass Outer {\n"
            + "  static class C {\n    void foo() {\n    }\n  }\n"
            + "  static class D extends C {\n  }\n"
            + "  static class E extends D {\n  }\n"
            + "}\n";
    String outerNew =
        "package pkg;\nclass Outer {\n"
            + "  static class C {\n    void foo() {\n    }\n  }\n"
            + "  static class D extends C {\n    @Override\n    void foo() {\n    }\n  }\n"
            + "  static class E extends D {\n  }\n"
            + "}\n";
    Side oldSide = Side.of(List.of(file("pkg/Outer.java", outerOld)));
    Side newSide = Side.of(List.of(file("pkg/Outer.java", outerNew)));

    assertThat(lookupChanges(oldSide, newSide, Set.of("pkg.Outer.D")))
        .contains(new LookupChange("pkg.Outer.E", "pkg.Outer.C", NO_ARGS_FOO));
  }

  @Test
  void unresolvableSuperclassEndsTheChainQuietly() {
    // Thread is a JDK type: no facts for it, so D's chain is just [D]; adding an override in D
    // changes nothing for D itself (no subclass), and must not throw.
    Side oldSide =
        Side.of(List.of(file("pkg/D.java", "package pkg;\nclass D extends Thread {\n}\n")));
    Side newSide =
        Side.of(
            List.of(
                file(
                    "pkg/D.java",
                    "package pkg;\nclass D extends Thread {\n  @Override\n  public void run() {\n  }\n}\n")));

    assertThat(newSide.directSuperclassFqn()).doesNotContainKey("pkg.D");
    assertThat(lookupChanges(oldSide, newSide, Set.of("pkg.D"))).isEmpty();
  }

  @Test
  void abstractAndInterfaceTypesAreNotConcrete() {
    Side side =
        Side.of(
            List.of(
                file("pkg/A.java", "package pkg;\nabstract class A {\n}\n"),
                file("pkg/I.java", "package pkg;\ninterface I {\n}\n"),
                file("pkg/K.java", "package pkg;\nclass K {\n}\n")));

    assertThat(side.typesByFqn().get("pkg.A").concrete()).isFalse();
    assertThat(side.typesByFqn().get("pkg.I").concrete()).isFalse();
    assertThat(side.typesByFqn().get("pkg.K").concrete()).isTrue();
  }

  /** JLS §6.4.1: a single-type import shadows a same-package type of the same simple name. */
  @Test
  void singleTypeImportShadowsSamePackageType() {
    Side side =
        Side.of(
            List.of(
                file("p/Foo.java", "package p;\nclass Foo {\n}\n"),
                file("q/Foo.java", "package q;\npublic class Foo {\n}\n"),
                file("p/X.java", "package p;\nimport q.Foo;\nclass X extends Foo {\n}\n"),
                file("p/Y.java", "package p;\nclass Y extends Foo {\n}\n")));

    assertThat(side.directSuperclassFqn()).containsEntry("p.X", "q.Foo").containsEntry("p.Y", "p.Foo");
  }
}
