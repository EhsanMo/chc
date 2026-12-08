package chc.conceptual;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConceptualCouplingCalculatorTest {

  @TempDir Path tempDir;

  @Test
  void classesWithSharedTermsHaveHighCoCC() throws Exception {
    createClass("UserService.java", """
        package pkg;
        /** User service for managing user accounts. */
        public class UserService {
          private UserRepository repository;
          public User findUser(String name) { return null; }
          public void saveUser(User user) {}
        }
        """);
    createClass("UserRepository.java", """
        package pkg;
        /** Repository for user data access. */
        public class UserRepository {
          public User findById(String id) { return null; }
          public void save(User user) {}
        }
        """);
    createClass("UnrelatedHelper.java", """
        package pkg;
        /** Math helper for unrelated computations. */
        public class UnrelatedHelper {
          public int compute(int x) { return x * 2; }
        }
        """);

    var cocc = ConceptualCouplingCalculator.compute(tempDir);
    Double value = cocc.get(new ConceptualCouplingCalculator.PairFqn("pkg.UserService", "pkg.UserRepository"));
    assertThat(value).isNotNull();
    assertThat(value).isGreaterThan(0.0);
  }

  @Test
  void unrelatedClassesHaveLowCoCC() throws Exception {
    createClass("MathHelper.java", """
        package pkg;
        /** Utility for mathematical calculations. */
        public class MathHelper {
          public int add(int a, int b) { return a + b; }
          public int multiply(int a, int b) { return a * b; }
        }
        """);
    createClass("StringUtils.java", """
        package pkg;
        /** Utility for string manipulation. */
        public class StringUtils {
          public String reverse(String s) { return new StringBuilder(s).reverse().toString(); }
          public String upper(String s) { return s.toUpperCase(); }
        }
        """);
    createClass("ThirdUnrelated.java", """
        package pkg;
        /** Third unrelated class for IDF calculation. */
        public class ThirdUnrelated {
          public void placeholder() {}
        }
        """);

    var cocc = ConceptualCouplingCalculator.compute(tempDir);
    Double value = cocc.get(new ConceptualCouplingCalculator.PairFqn("pkg.MathHelper", "pkg.StringUtils"));
    assertThat(value).isNotNull();
    assertThat(value).isLessThan(0.5);
  }

  @Test
  void selfPairsAreNotIncluded() throws Exception {
    createClass("Only.java", """
        package pkg;
        public class Only { public void doIt() {} }
        """);
    createClass("Another.java", """
        package pkg;
        public class Another { public void helper() {} }
        """);

    var cocc = ConceptualCouplingCalculator.compute(tempDir);
    assertThat(cocc).doesNotContainKey(new ConceptualCouplingCalculator.PairFqn("pkg.Only", "pkg.Only"));
  }

  @Test
  void wantedPairsOverloadMatchesAllPairsOverloadForRequestedPairsOnly() throws Exception {
    createClass("UserService.java", """
        package pkg;
        /** User service for managing user accounts. */
        public class UserService {
          private UserRepository repository;
          public User findUser(String name) { return null; }
          public void saveUser(User user) {}
        }
        """);
    createClass("UserRepository.java", """
        package pkg;
        /** Repository for user data access. */
        public class UserRepository {
          public User findById(String id) { return null; }
          public void save(User user) {}
        }
        """);
    createClass("UnrelatedHelper.java", """
        package pkg;
        /** Math helper for unrelated computations. */
        public class UnrelatedHelper {
          public int compute(int x) { return x * 2; }
        }
        """);

    var wantedPair =
        new ConceptualCouplingCalculator.PairFqn("pkg.UserService", "pkg.UserRepository");
    Map<ConceptualCouplingCalculator.PairFqn, Double> allPairs =
        ConceptualCouplingCalculator.compute(tempDir);
    Map<ConceptualCouplingCalculator.PairFqn, Double> wantedOnly =
        ConceptualCouplingCalculator.compute(tempDir, Set.of(wantedPair));

    assertThat(wantedOnly).hasSize(1);
    assertThat(wantedOnly.get(wantedPair)).isEqualTo(allPairs.get(wantedPair));
  }

  private void createClass(String filename, String content) throws Exception {
    java.nio.file.Files.writeString(tempDir.resolve(filename), content);
  }
}
