package chc.propagation;

import static org.assertj.core.api.Assertions.assertThat;

import chc.changes.AtomicChange;
import chc.changes.MethodSignature;
import chc.history.Transaction;
import chc.structure.PairMetrics;
import chc.structure.StructuralFixture;
import chc.structure.StructuralGraphBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Builds a real (client, server) {@link PairMetrics} via {@link StructuralGraphBuilder} on a
 * small fixture, then checks {@link ChangeClassifier} against hand-constructed {@link
 * AtomicChange}s covering every matching rule in the classifier's rule table.
 */
class ChangeClassifierTest {

  private final ChangeClassifier classifier = new ChangeClassifier();
  private static final MethodSignature NO_ARGS = new MethodSignature("ping", List.of());

  private PairMetrics buildPair(Path tempDir, String server, String field) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public int value;
              public void ping() {}
              public void other() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { server.ping(); }
            }
            """);
    List<PairMetrics> pairs = new StructuralGraphBuilder().build(tempDir);
    Optional<PairMetrics> pair =
        pairs.stream()
            .filter(p -> p.key().client().equals("pkg.Client") && p.key().server().equals("pkg.Server"))
            .findFirst();
    assertThat(pair).isPresent();
    return pair.get();
  }

  @Test
  void addClassIsExposingWhenPairHasAnyUsage(@TempDir Path tempDir) throws IOException {
    PairMetrics pair = buildPair(tempDir, "pkg.Server", null);

    assertThat(classifier.classify(pair, new AtomicChange.AddClass("pkg.Server")))
        .isEqualTo(Visibility.EXPOSING);
  }

  @Test
  void addClassIsHiddenForAnUnrelatedType(@TempDir Path tempDir) throws IOException {
    PairMetrics pair = buildPair(tempDir, "pkg.Server", null);

    assertThat(classifier.classify(pair, new AtomicChange.AddClass("pkg.Unrelated")))
        .isEqualTo(Visibility.HIDDEN);
  }

  @Test
  void changeMethodIsExposingWhenClientCallsThatMethodName(@TempDir Path tempDir)
      throws IOException {
    PairMetrics pair = buildPair(tempDir, "pkg.Server", null);

    assertThat(
            classifier.classify(
                pair, new AtomicChange.ChangeMethod("pkg.Server", NO_ARGS, true)))
        .isEqualTo(Visibility.EXPOSING);
  }

  @Test
  void changeMethodIsHiddenWhenClientNeverCallsThatMethodName(@TempDir Path tempDir)
      throws IOException {
    PairMetrics pair = buildPair(tempDir, "pkg.Server", null);

    assertThat(
            classifier.classify(
                pair,
                new AtomicChange.ChangeMethod("pkg.Server", new MethodSignature("other", List.of()), true)))
        .isEqualTo(Visibility.HIDDEN);
  }

  @Test
  void lookupChangeMatchesOnTheStaticDeclaringType(@TempDir Path tempDir) throws IOException {
    PairMetrics pair = buildPair(tempDir, "pkg.Server", null);

    assertThat(
            classifier.classify(
                pair, new AtomicChange.LookupChange("pkg.SomeSubtype", "pkg.Server", NO_ARGS)))
        .isEqualTo(Visibility.EXPOSING);
  }

  @Test
  void addFieldIsExposingWhenClientReadsThatField(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public int value;
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { int v = server.value; }
            }
            """);
    List<PairMetrics> pairs = new StructuralGraphBuilder().build(tempDir);
    PairMetrics pair =
        pairs.stream()
            .filter(p -> p.key().client().equals("pkg.Client") && p.key().server().equals("pkg.Server"))
            .findFirst()
            .orElseThrow();

    assertThat(classifier.classify(pair, new AtomicChange.AddField("pkg.Server", "value")))
        .isEqualTo(Visibility.EXPOSING);
    assertThat(classifier.classify(pair, new AtomicChange.AddField("pkg.Server", "other")))
        .isEqualTo(Visibility.HIDDEN);
  }

  @Test
  void initializerChangeFallsBackToImplementationAccessRatio_exposingWhenPresent(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public int value;
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { int v = server.value; }
            }
            """);
    List<PairMetrics> pairs = new StructuralGraphBuilder().build(tempDir);
    PairMetrics pair =
        pairs.stream()
            .filter(p -> p.key().client().equals("pkg.Client") && p.key().server().equals("pkg.Server"))
            .findFirst()
            .orElseThrow();
    assertThat(pair.implAccessRatio()).isGreaterThan(0.0);

    assertThat(classifier.classify(pair, new AtomicChange.AddInstanceInit("pkg.Server", 0)))
        .isEqualTo(Visibility.EXPOSING);
  }

  @Test
  void initializerChangeFallsBackToImplementationAccessRatio_hiddenWhenAbsent(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              public void go(Server server) { server.ping(); }
            }
            """);
    List<PairMetrics> pairs = new StructuralGraphBuilder().build(tempDir);
    PairMetrics pair =
        pairs.stream()
            .filter(p -> p.key().client().equals("pkg.Client") && p.key().server().equals("pkg.Server"))
            .findFirst()
            .orElseThrow();
    assertThat(pair.implAccessRatio()).isEqualTo(0.0);

    assertThat(classifier.classify(pair, new AtomicChange.AddInstanceInit("pkg.Server", 0)))
        .isEqualTo(Visibility.HIDDEN);
  }

  @Test
  void classifyCommitIsExposingWhenAnyRelevantChangeIsExposing(@TempDir Path tempDir)
      throws IOException {
    PairMetrics pair = buildPair(tempDir, "pkg.Server", null);
    Transaction commit =
        new Transaction(
            "sha1", "msg", Instant.parse("2024-01-01T00:00:00Z"), 1, List.of(), Set.of(), 0);

    CommitClassification result =
        classifier.classifyCommit(
            commit,
                List.of(
                    new AtomicChange.ChangeMethod("pkg.Server", new MethodSignature("other", List.of()), true),
                    new AtomicChange.ChangeMethod("pkg.Server", NO_ARGS, true)),
            pair);

    assertThat(result.sha()).isEqualTo("sha1");
    assertThat(result.commitTime()).isEqualTo(Instant.parse("2024-01-01T00:00:00Z"));
    assertThat(result.visibility()).isEqualTo(Visibility.EXPOSING);
    assertThat(result.changes()).hasSize(2);
  }

  @Test
  void classifyCommitIsHiddenWhenNoRelevantChangeIsExposing(@TempDir Path tempDir)
      throws IOException {
    PairMetrics pair = buildPair(tempDir, "pkg.Server", null);
    Transaction commit =
        new Transaction(
            "sha2", "msg", Instant.parse("2024-01-01T00:00:00Z"), 1, List.of(), Set.of(), 0);

    CommitClassification result =
        classifier.classifyCommit(
            commit,
            List.of(new AtomicChange.ChangeMethod("pkg.Server", new MethodSignature("other", List.of()), true)),
            pair);

    assertThat(result.visibility()).isEqualTo(Visibility.HIDDEN);
  }

  @Test
  void bodyOnlyChangeMethodIsHiddenWhenImplAccessRatioIsZero(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              public void go(Server server) { server.ping(); }
            }
            """);
    List<PairMetrics> pairs = new StructuralGraphBuilder().build(tempDir);
    PairMetrics pair =
        pairs.stream()
            .filter(
                p ->
                    p.key().client().equals("pkg.Client")
                        && p.key().server().equals("pkg.Server"))
            .findFirst()
            .orElseThrow();
    assertThat(pair.implAccessRatio()).isEqualTo(0.0);

    assertThat(
            classifier.classify(
                pair,
                new AtomicChange.ChangeMethod("pkg.Server", NO_ARGS, false)))
        .isEqualTo(Visibility.HIDDEN);
  }

  @Test
  void bodyOnlyChangeMethodIsExposingWhenImplAccessRatioIsPositive(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public int value;
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { int v = server.value; }
            }
            """);
    List<PairMetrics> pairs = new StructuralGraphBuilder().build(tempDir);
    PairMetrics pair =
        pairs.stream()
            .filter(
                p ->
                    p.key().client().equals("pkg.Client")
                        && p.key().server().equals("pkg.Server"))
            .findFirst()
            .orElseThrow();
    assertThat(pair.implAccessRatio()).isGreaterThan(0.0);

    assertThat(
            classifier.classify(
                pair,
                new AtomicChange.ChangeMethod("pkg.Server", NO_ARGS, false)))
        .isEqualTo(Visibility.EXPOSING);
  }

  @Test
  void classifyCommitDropsChangesForUnrelatedTypes(@TempDir Path tempDir) throws IOException {
    PairMetrics pair = buildPair(tempDir, "pkg.Server", null);
    Transaction commit =
        new Transaction(
            "sha3", "msg", Instant.parse("2024-01-01T00:00:00Z"), 1, List.of(), Set.of(), 0);

    CommitClassification result =
        classifier.classifyCommit(
            commit, List.of(new AtomicChange.AddClass("pkg.SomethingElse")), pair);

    assertThat(result.changes()).isEmpty();
    assertThat(result.visibility()).isEqualTo(Visibility.HIDDEN);
  }
}
