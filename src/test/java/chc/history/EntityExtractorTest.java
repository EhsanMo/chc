package chc.history;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class EntityExtractorTest {

  @Test
  void extractsTheTopLevelTypeFqnFromASimpleFile() {
    EntityExtractor.Result result =
        EntityExtractor.extract(
            "pkg/Server.java",
            source(
                """
                package pkg;
                public class Server {
                  public void ping() {}
                }
                """));

    assertThat(result.topLevelFqns()).containsExactly("pkg.Server");
    assertThat(result.nestedTypeCount()).isZero();
  }

  @Test
  void countsButDoesNotExposeNestedTypesAsEntities() {
    EntityExtractor.Result result =
        EntityExtractor.extract(
            "pkg/Outer.java",
            source(
                """
                package pkg;
                public class Outer {
                  static class Inner {}
                  class InnerToo {}
                }
                """));

    assertThat(result.topLevelFqns()).containsExactly("pkg.Outer");
    assertThat(result.nestedTypeCount()).isEqualTo(2);
  }

  @Test
  void aFileCanDeclareMultipleTopLevelTypes() {
    EntityExtractor.Result result =
        EntityExtractor.extract(
            "pkg/Multi.java",
            source(
                """
                package pkg;
                public class Multi {}
                class Helper {}
                """));

    assertThat(result.topLevelFqns()).containsExactlyInAnyOrder("pkg.Multi", "pkg.Helper");
  }

  @Test
  void aTypeInTheDefaultPackageHasNoPackagePrefix() {
    EntityExtractor.Result result =
        EntityExtractor.extract(
            "NoPackage.java",
            source(
                """
                public class NoPackage {}
                """));

    assertThat(result.topLevelFqns()).containsExactly("NoPackage");
  }

  @Test
  void anUnparsableFileIsSkippedQuietlyRatherThanThrowing() {
    EntityExtractor.Result result = EntityExtractor.extract("pkg/Broken.java", source("{{{ not java"));

    assertThat(result.topLevelFqns()).isEmpty();
    assertThat(result.nestedTypeCount()).isZero();
  }

  private static byte[] source(String content) {
    return content.getBytes(StandardCharsets.UTF_8);
  }
}
