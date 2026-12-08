package chc.changes;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Guards the validator-removal speed fix: switch-expression {@code yield} must still parse (RAW
 * would break it), and the validator must really be gone (Java 21 preview {@code _} is rejected
 * only by the validator).
 */
final class ParserSupportTest {

  private static final String SOURCE =
      """
      package pkg;
      class A {
        int arrow(int k) {
          return switch (k) {
            case 1 -> { yield k + 1; }
            default -> 0;
          };
        }
        int colon(int k) {
          return switch (k) {
            case 1: yield 2;
            default: yield 0;
          }
          ;
        }
      }
      """;

  @Test
  void switchExpressionYieldSurvivesSnapshotExtraction() {
    var snapshots = ClassSnapshotExtractor.extract("A.java", SOURCE.getBytes(StandardCharsets.UTF_8));

    assertThat(snapshots).containsKey("pkg.A");
    String members =
        snapshots.get("pkg.A").members().values().stream()
            .map(Object::toString)
            .collect(Collectors.joining("\n"));
    assertThat(members).contains("yield k + 1").contains("yield 2");
  }

  @Test
  void switchExpressionYieldSurvivesHierarchyParse() {
    TypeHierarchyIndex.FileFacts facts =
        TypeHierarchyIndex.parse("A.java", SOURCE.getBytes(StandardCharsets.UTF_8));

    assertThat(facts.packageName()).isEqualTo("pkg");
    assertThat(facts.types()).extracting(TypeHierarchyIndex.TypeFacts::fqn).containsExactly("pkg.A");
  }

  @Test
  void validatorIsRemovedButJava21IsKept() {
    var result =
        new JavaParser(ParserSupport.withoutValidation(new ParserConfiguration()))
            .parse("class A { void f(){ int _ = 1; } }");

    assertThat(result.getProblems()).isEmpty();
    assertThat(result.isSuccessful()).isTrue();
  }
}
