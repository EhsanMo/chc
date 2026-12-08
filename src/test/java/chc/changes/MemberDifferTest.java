package chc.changes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@link MemberDiffer.Result#dispatchRelevantFqns()} must name exactly the FQNs whose dispatch
 * shape changed this commit — {@link DispatchResolver} scopes its whole-checkout resolution to
 * this set (plus their transitive subclasses), so a wrong set here silently breaks {@code LC}.
 */
final class MemberDifferTest {

  private static Map<String, ClassSnapshot> snapshot(String path, String source) {
    return ClassSnapshotExtractor.extract(path, source.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void addClass_isDispatchRelevantForThatFqnOnly() {
    Map<String, ClassSnapshot> oldSide = Map.of();
    Map<String, ClassSnapshot> newSide = snapshot("Widget.java", "package pkg;\nclass Widget {\n}\n");

    MemberDiffer.Result result = MemberDiffer.diff(oldSide, newSide);

    assertThat(result.dispatchRelevantFqns()).containsExactly("pkg.Widget");
  }

  @Test
  void deleteClass_isDispatchRelevantForThatFqnOnly() {
    Map<String, ClassSnapshot> oldSide = snapshot("Doomed.java", "package pkg;\nclass Doomed {\n}\n");
    Map<String, ClassSnapshot> newSide = Map.of();

    MemberDiffer.Result result = MemberDiffer.diff(oldSide, newSide);

    assertThat(result.dispatchRelevantFqns()).containsExactly("pkg.Doomed");
  }

  @Test
  void extendsChange_isDispatchRelevantForThatFqnOnly() {
    Map<String, ClassSnapshot> oldSide = snapshot("D.java", "package pkg;\nclass D {\n}\n");
    Map<String, ClassSnapshot> newSide =
        snapshot("D.java", "package pkg;\nclass D extends C {\n}\n");

    MemberDiffer.Result result = MemberDiffer.diff(oldSide, newSide);

    assertThat(result.dispatchRelevantFqns()).containsExactly("pkg.D");
  }

  @Test
  void addMethod_isDispatchRelevantForThatFqnOnly() {
    Map<String, ClassSnapshot> oldSide = snapshot("D.java", "package pkg;\nclass D {\n}\n");
    Map<String, ClassSnapshot> newSide =
        snapshot("D.java", "package pkg;\nclass D {\n  void foo() {\n  }\n}\n");

    MemberDiffer.Result result = MemberDiffer.diff(oldSide, newSide);

    assertThat(result.dispatchRelevantFqns()).containsExactly("pkg.D");
  }

  @Test
  void deleteMethod_isDispatchRelevantForThatFqnOnly() {
    Map<String, ClassSnapshot> oldSide =
        snapshot("D.java", "package pkg;\nclass D {\n  void foo() {\n  }\n}\n");
    Map<String, ClassSnapshot> newSide = snapshot("D.java", "package pkg;\nclass D {\n}\n");

    MemberDiffer.Result result = MemberDiffer.diff(oldSide, newSide);

    assertThat(result.dispatchRelevantFqns()).containsExactly("pkg.D");
  }

  @Test
  void modifierChange_isDispatchRelevantForThatFqnOnly() {
    Map<String, ClassSnapshot> oldSide =
        snapshot("D.java", "package pkg;\nclass D {\n  void foo() {\n  }\n}\n");
    Map<String, ClassSnapshot> newSide =
        snapshot("D.java", "package pkg;\nclass D {\n  public void foo() {\n  }\n}\n");

    MemberDiffer.Result result = MemberDiffer.diff(oldSide, newSide);

    assertThat(result.dispatchRelevantFqns()).containsExactly("pkg.D");
  }

  @Test
  void bodyOnlyChange_isNotDispatchRelevant() {
    Map<String, ClassSnapshot> oldSide =
        snapshot("D.java", "package pkg;\nclass D {\n  void foo() {\n    int x = 1;\n  }\n}\n");
    Map<String, ClassSnapshot> newSide =
        snapshot("D.java", "package pkg;\nclass D {\n  void foo() {\n    int x = 2;\n  }\n}\n");

    MemberDiffer.Result result = MemberDiffer.diff(oldSide, newSide);

    assertThat(result.dispatchRelevantFqns()).isEmpty();
  }

  @Test
  void onlyTheChangedFqnIsReported_notUnrelatedUnchangedClasses() {
    Map<String, ClassSnapshot> oldSide = new java.util.LinkedHashMap<>();
    oldSide.putAll(snapshot("D.java", "package pkg;\nclass D {\n}\n"));
    oldSide.putAll(snapshot("Unrelated.java", "package pkg;\nclass Unrelated {\n}\n"));
    Map<String, ClassSnapshot> newSide = new java.util.LinkedHashMap<>();
    newSide.putAll(snapshot("D.java", "package pkg;\nclass D {\n  void foo() {\n  }\n}\n"));
    newSide.putAll(snapshot("Unrelated.java", "package pkg;\nclass Unrelated {\n}\n"));

    MemberDiffer.Result result = MemberDiffer.diff(oldSide, newSide);

    assertThat(result.dispatchRelevantFqns()).containsExactly("pkg.D");
  }
}
