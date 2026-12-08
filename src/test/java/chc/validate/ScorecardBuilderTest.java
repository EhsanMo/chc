package chc.validate;

import static org.assertj.core.api.Assertions.assertThat;

import static org.assertj.core.api.Assertions.within;

import chc.classmetrics.ClassMetrics;
import chc.classmetrics.ClassMetricsCalculator;
import chc.fixture.FixtureRepoBuilder;
import chc.history.HistoryExtractor;
import chc.history.InterfaceStabilityCalculator;
import chc.history.Transaction;
import chc.idc.VolatilityTable;
import chc.score.AnalysisReport;
import chc.score.RepoScorer;
import chc.structure.PairMetrics;
import chc.structure.StructuralGraphBuilder;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link ScorecardBuilder#build(java.nio.file.Path)} end-to-end by constructing a minimal
 * fixture repo with structural dependencies and commit history spanning the one-year filter
 * boundary. Verifies that the full pipeline (structural graph, history filtering, co-change
 * scoring, class metrics, SLOC counting) produces a scorecard with expected structure and
 * wiring.
 */
class ScorecardBuilderTest {

  @Test
  void buildsAScorecardWithExpectedEntriesAndStructure() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      // Add commits after the one-year boundary to survive FirstYearFilter
      // 400 days past bootstrap ≈ Feb 2021
      Instant commit1 = bootstrap.plus(Duration.ofDays(400));
      Instant commit2 = commit1.plus(Duration.ofDays(1));
      Instant commit3 = commit2.plus(Duration.ofDays(1));

      // Bootstrap: create both Server and Client classes with a structural dependency
      // Client holds a field of type Server
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void execute() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server;
                public void init(Server s) {
                  this.server = s;
                }
                public void run() {
                  server.process();
                }
              }
              """)
          .commit("bootstrap: add Server and Client", bootstrap);

      // First post-one-year commit: modify Server (interface change) and co-change Client
      // This creates a co-occurrence where both files are touched in the same commit
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void execute() {}
                public void shutdown() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server;
                public void init(Server s) {
                  this.server = s;
                }
                public void run() {
                  server.process();
                }
                public void stop() {
                  server.shutdown();
                }
              }
              """)
          .commit("add shutdown() and call it from Client", commit1);

      // Second post-one-year commit: modify Server only, no co-change with Client
      // This provides a Server-only change for the propagation matrix
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                private boolean active = true;
                public void process() {}
                public void execute() {}
                public void shutdown() {
                  active = false;
                }
              }
              """)
          .commit("add active field to Server", commit2);

      // Third post-one-year commit: co-change again with Client
      // Ensures we have multiple co-changes for the headline window
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                private boolean active = true;
                public void process() {}
                public void execute() {}
                public void shutdown() {
                  active = false;
                }
                public boolean isActive() {
                  return active;
                }
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server;
                public void init(Server s) {
                  this.server = s;
                }
                public void run() {
                  if (server.isActive()) {
                    server.process();
                  }
                }
                public void stop() {
                  server.shutdown();
                }
              }
              """)
          .commit("add isActive() check in Client", commit3);

      // Now build the scorecard using the fixture repo
      Scorecard scorecard = new ScorecardBuilder().build(repo.workingDir());

      // Assertions: verify structure and wiring, not exact values

      // 1. Scorecard has entries
      assertThat(scorecard.entries()).as("scorecard entries should be non-empty").isNotEmpty();

      // 2. Scorecard contains required entries by name
      var entryNames =
          scorecard.entries().stream()
              .map(ScorecardEntry::name)
              .collect(java.util.stream.Collectors.toSet());

      assertThat(entryNames).as("usedApiSurfaceSize entry").contains("usedApiSurfaceSize");
      assertThat(entryNames).as("instabilityFactor entry").contains("instabilityFactor");
      assertThat(entryNames).as("cocc entry").contains("cocc");
      assertThat(entryNames).as("sloc entry").contains("sloc");
      assertThat(entryNames).as("cbo entry (class-level metric)").contains("cbo");
      assertThat(entryNames)
          .as("SGC rows")
          .contains("sgcEdgeGrade", "sgcEdgeUsage", "sgcMeanGrade", "sgcUnstableShare", "sgcSevereShare");

      // 3. Verify all 10 DependencyKind entries and key metric entries are present
      assertThat(entryNames)
          .as("contains all dependency kind entries")
          .contains(
              "dependencyKind:INHERITANCE",
              "dependencyKind:INTERFACE_IMPL",
              "dependencyKind:FIELD_TYPE",
              "dependencyKind:PARAM_TYPE",
              "dependencyKind:RETURN_TYPE",
              "dependencyKind:LOCAL_VAR",
              "dependencyKind:THROWS",
              "dependencyKind:ANNOTATION",
              "dependencyKind:GENERIC_BOUND",
              "dependencyKind:STATIC_IMPORT");

      // Verify key pair-level metrics are present
      assertThat(entryNames)
          .as("contains pair-level metrics")
          .contains(
              "implAccessRatio",
              "clientMethodCount",
              "sumImplAlpha",
              "sumIfaceAlpha",
              "attributeReferenceCount",
              "methodInvocationCount",
              "methodSitePairs",
              "cdbc",
              "icpWeight",
              "mpc",
              "dac",
              "dacPrime",
              "instabilityFactor");

      // Verify IDC rows are present
      assertThat(entryNames)
          .as("contains IDC rows")
          .contains("idcEdgeRisk", "idc", "idcUnweighted");

      // Verify IDC decoupling rows are present
      assertThat(entryNames)
          .as("contains IDC decoupling rows")
          .contains("idcShield", "idcDecoupling", "idcAbsorbed");

      // Verify the idcNet x cocc combo row is present
      assertThat(entryNames)
          .as("contains idcNet x cocc combo row")
          .contains("idcNetXCocc");

      // Verify class-level metrics are present (may be filtered if no class data)
      assertThat(entryNames)
          .as("contains class-level metrics if available")
          .containsAnyOf("cbo", "cboPrime", "ce", "ca", "lcom", "wmc", "dit", "abstractness");

      // 4. Verify RFC is NOT scored (explicitly excluded per the docs)
      assertThat(entryNames)
          .as("rfc should not be scored")
          .noneMatch(name -> name.equals("rfc"));

      // 5. Verify that precision/recall thresholds are null (documented as always-null)
      for (ScorecardEntry entry : scorecard.entries()) {
        assertThat(entry.precisionAtThreshold())
            .as("precisionAtThreshold for entry " + entry.name() + " should be null")
            .isNull();
        assertThat(entry.recallAtThreshold())
            .as("recallAtThreshold for entry " + entry.name() + " should be null")
            .isNull();
      }

      // 5b. Verify direction field is +1 or -1 for every entry
      for (ScorecardEntry entry : scorecard.entries()) {
        assertThat(entry.direction())
            .as("direction for entry " + entry.name())
            .isIn(+1, -1);
      }

      // 5c. SLOC self-row: aucGivenSloc must be null
      scorecard.entries().stream()
          .filter(e -> "sloc".equals(e.name()))
          .findFirst()
          .ifPresent(
              slocEntry ->
                  assertThat(slocEntry.aucGivenSloc())
                      .as("sloc self-row aucGivenSloc should be null")
                      .isNull());

      // 6. With a small fixture, verify at least some entries have data (n >= 1)
      // or have INSUFFICIENT_EVIDENCE verdict if n < MIN_N (10)
      long entriesWithData = scorecard.entries().stream().filter(e -> e.n() >= 1).count();
      long entriesWithInsufficientEvidence =
          scorecard.entries().stream()
              .filter(e -> e.verdict() == Verdict.INSUFFICIENT_EVIDENCE)
              .count();

      assertThat(entriesWithData + entriesWithInsufficientEvidence)
          .as("at least some entries should have data or insufficient-evidence verdict")
          .isGreaterThan(0);

      // 7. Verify verdict classification is one of the valid enum values
      for (ScorecardEntry entry : scorecard.entries()) {
        assertThat(entry.verdict())
            .as("verdict for entry " + entry.name())
            .isIn(
                Verdict.PREDICTIVE,
                Verdict.SIZE_CONFOUNDED,
                Verdict.NO_SIGNAL,
                Verdict.INSUFFICIENT_EVIDENCE);
      }
    }
  }

  @Test
  void fiveArgOverloadProducesSameScorecardAsSingleArgOverload() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      Instant commit1 = bootstrap.plus(Duration.ofDays(400));

      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server;
                public void run() {
                  server.process();
                }
              }
              """)
          .commit("bootstrap: add Server and Client", bootstrap);

      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void shutdown() {}
              }
              """)
          .commit("add shutdown() to Server", commit1);

      Path root = repo.workingDir();
      List<PairMetrics> allPairs = new StructuralGraphBuilder().build(root);
      AnalysisReport report = new RepoScorer().analyze(root);
      List<ClassMetrics> classMetrics = new ClassMetricsCalculator().build(root, allPairs);
      List<Transaction> transactions = new HistoryExtractor().extract(root);

      Scorecard viaPrecomputedInputs =
          new ScorecardBuilder().build(root, allPairs, report, classMetrics, transactions);
      Scorecard viaSingleArg = new ScorecardBuilder().build(root);

      assertThat(viaPrecomputedInputs).isEqualTo(viaSingleArg);
    }
  }

  @Test
  void kFromVolatilityMatchesInterfaceStabilityCalculatorAcrossMixedHistoryDepths()
      throws Exception {
    // ScorecardBuilder derives k from the VolatilityTable instead of its own
    // per-server history pass. Foo/Bar/Baz are touched at mixed depths (3/2/1 — Baz only by
    // its own creation commit).
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "pkg/Foo.java",
              """
              package pkg;
              public class Foo {
                public void a() {}
              }
              """)
          .writeFile(
              "pkg/Bar.java",
              """
              package pkg;
              public class Bar {
                private int x;
              }
              """)
          .writeFile(
              "pkg/Baz.java",
              """
              package pkg;
              public class Baz {
                public void untouched() {}
              }
              """)
          .commit("add Foo, Bar, Baz");
      repo.writeFile(
              "pkg/Foo.java",
              """
              package pkg;
              public class Foo {
                public void a() {}
                public void b() {}
              }
              """)
          .commit("Foo: add public b (interface change)");
      repo.writeFile(
              "pkg/Foo.java",
              """
              package pkg;
              public class Foo {
                public void a() { int y = 1; }
                public void b() {}
              }
              """)
          .writeFile(
              "pkg/Bar.java",
              """
              package pkg;
              public class Bar {
                private int x = 2;
              }
              """)
          .commit("body-only edits (implementation change)");

      Path root = repo.workingDir();
      List<Transaction> history = new HistoryExtractor().extract(root);
      VolatilityTable volatility = VolatilityTable.estimate(root, history);

      for (String fqn : List.of("pkg.Foo", "pkg.Bar", "pkg.Baz")) {
        double expected = InterfaceStabilityCalculator.k(root, history, fqn);
        assertThat(ScorecardBuilder.kFromVolatility(volatility, fqn))
            .as("k(%s) from volatility should match the per-file history pass", fqn)
            .isCloseTo(expected, within(1e-12));
      }
      // Baz's only touching commit is its own ADD, excluded from n_d.
      assertThat(volatility.touching("pkg.Baz")).as("Baz's only commit was its own ADD").isZero();
    }
  }

  @Test
  void kFromVolatilityDefaultsToOneWhenEntityHasNoHistoryAtAll() {
    // A class outside a shallow clone's fetched depth (e.g. the Netty audit's /tmp/netty
    // checkout) never appears in any Transaction, so touching() == 0 and raw() is NaN.
    // ScorecardBuilder must fall back to the same "assume stable" default
    // InterfaceStabilityCalculator#k documents for its own empty-history branch.
    VolatilityTable volatility = VolatilityTable.fromCounts(Map.of(), 10.0);
    assertThat(volatility.touching("pkg.NeverSeen")).isZero();
    assertThat(ScorecardBuilder.kFromVolatility(volatility, "pkg.NeverSeen")).isEqualTo(1.0);
  }

  @Test
  void invertedDirectionIsDetected() {
    // AUC = 0.35 → direction = -1, adjustedAuc = 0.65
    ScorecardEntry entry =
        new ScorecardEntry(
            "ca", 0.1, 0.35, -1, 0.62, null, null, 0.9, 20, Verdict.PREDICTIVE);
    assertThat(entry.direction()).isEqualTo(-1);
    assertThat(entry.verdict()).isEqualTo(Verdict.PREDICTIVE);
  }

  @Test
  void classifyInvertedPredictorIsNotSizeConfounded() {
    // Simulate ca: AUC 0.39 (inverted, strong signal), aucGivenSloc after rank-residualize
    // With the fixed classifier, adjustedAuc = 1 - 0.39 = 0.61, excess = 0.11
    // residualAuc = 1 - 0.58 = 0.42, residualExcess = -0.08 < 0.5 * 0.11 → SIZE_CONFOUNDED
    // But if aucGivenSloc is strong enough (e.g. 0.40 → residualAuc = 0.60), it's PREDICTIVE
    Verdict v1 = classify(20, 0.39, 0.40);
    assertThat(v1).isEqualTo(Verdict.PREDICTIVE);

    // Weak residual: aucGivenSloc = 0.58 → residualAuc = 1 - 0.58 = 0.42, excess = -0.08
    Verdict v2 = classify(20, 0.39, 0.58);
    assertThat(v2).isEqualTo(Verdict.SIZE_CONFOUNDED);
  }

  @Test
  void perMetricNIsIndependent() {
    // Each metric can have a different n based on classMetrics availability
    ScorecardEntry pairMetric =
        new ScorecardEntry(
            "usedApiSurfaceSize", 0.4, 0.7, 1, 0.65, null, null, 0.9, 446, Verdict.PREDICTIVE);
    ScorecardEntry classMetric =
        new ScorecardEntry(
            "cbo", 0.1, 0.45, 1, 0.48, null, null, 0.85, 300, Verdict.NO_SIGNAL);
    assertThat(pairMetric.n()).isEqualTo(446);
    assertThat(classMetric.n()).isEqualTo(300);
  }

  @Test
  void deltaStabilitySpread() {
    // Spread > 0.3 means deltaStability < 0.7 — metric is unstable across windows
    ScorecardEntry stable =
        new ScorecardEntry(
            "mpc", 0.4, 0.75, 1, 0.70, null, null, 0.92, 20, Verdict.PREDICTIVE);
    ScorecardEntry unstable =
        new ScorecardEntry(
            "volatile_metric", 0.3, 0.65, 1, 0.60, null, null, 0.60, 20, Verdict.PREDICTIVE);
    assertThat(stable.deltaStability()).isGreaterThanOrEqualTo(0.9);
    assertThat(unstable.deltaStability()).isLessThan(0.7);
  }

  @Test
  void slocSelfRowHasNullAucGivenSloc() {
    ScorecardEntry sloc =
        new ScorecardEntry(
            "sloc", 0.1, 0.47, 1, null, null, null, 0.88, 446, Verdict.NO_SIGNAL);
    assertThat(sloc.aucGivenSloc()).isNull();
    assertThat(sloc.name()).isEqualTo("sloc");
  }

  @Test
  void classifyInsufficientEvidenceWhenTooFewPairs() {
    assertThat(classify(5, 0.8, 0.7)).isEqualTo(Verdict.INSUFFICIENT_EVIDENCE);
  }

  @Test
  void classifyNoSignalWhenAucNearChance() {
    assertThat(classify(20, 0.51, 0.52)).isEqualTo(Verdict.NO_SIGNAL);
    assertThat(classify(20, 0.49, 0.48)).isEqualTo(Verdict.NO_SIGNAL);
  }

  @Test
  void classifyNormalPredictor() {
    // AUC = 0.72, direction = +1, adjustedAuc = 0.72, excess = 0.22
    // aucGivenSloc = 0.68, residualExcess = 0.18 > 0.5 * 0.22 = 0.11 → PREDICTIVE
    assertThat(classify(20, 0.72, 0.68)).isEqualTo(Verdict.PREDICTIVE);
  }

  @Test
  void classifySizeConfoundedWhenResidualTooWeak() {
    // AUC = 0.72, direction = +1, excess = 0.22
    // aucGivenSloc = 0.54, residualExcess = 0.04 < 0.11 → SIZE_CONFOUNDED
    assertThat(classify(20, 0.72, 0.54)).isEqualTo(Verdict.SIZE_CONFOUNDED);
  }

  @Test
  void classifySizeConfoundedWhenAucGivenSlocBelowFloor() {
    // AUC = 0.65, direction = +1, excess = 0.15
    // aucGivenSloc = 0.53 < 0.55 floor → SIZE_CONFOUNDED
    assertThat(classify(20, 0.65, 0.53)).isEqualTo(Verdict.SIZE_CONFOUNDED);
  }

  @Test
  void classifySizeConfoundedWhenAucGivenSlocIsNull() {
    assertThat(classify(20, 0.72, (Double) null)).isEqualTo(Verdict.SIZE_CONFOUNDED);
  }

  private Verdict classify(int n, double auc, Double aucGivenSloc) {
    if (n < ScorecardBuilder.MIN_N || Double.isNaN(auc)) {
      return Verdict.INSUFFICIENT_EVIDENCE;
    }
    if (Math.abs(auc - 0.5) < ScorecardBuilder.NO_SIGNAL_MARGIN) {
      return Verdict.NO_SIGNAL;
    }
    int direction = auc < 0.5 ? -1 : 1;
    double adjustedAuc = direction < 0 ? 1.0 - auc : auc;
    double excess = adjustedAuc - 0.5;
    if (aucGivenSloc == null || Double.isNaN(aucGivenSloc)) {
      return Verdict.SIZE_CONFOUNDED;
    }
    double residualAuc = direction < 0 ? 1.0 - aucGivenSloc : aucGivenSloc;
    double residualExcess = residualAuc - 0.5;
    if (residualExcess < 0.5 * excess || residualAuc < ScorecardBuilder.SIZE_CONFOUND_FLOOR) {
      return Verdict.SIZE_CONFOUNDED;
    }
    return Verdict.PREDICTIVE;
  }

  /**
   * Bootstrap + three post-first-year commits: c1 changes Server and Client together, c2 changes
   * Server alone, c3 touches only an unrelated class. Shared by the holdout tests below.
   */
  private static void writeHoldoutFixture(FixtureRepoBuilder repo) throws Exception {
    Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
    Instant c1 = bootstrap.plus(Duration.ofDays(400));
    Instant c2 = c1.plus(Duration.ofDays(10));
    Instant c3 = c2.plus(Duration.ofDays(10));
    repo.writeFile(
            "src/main/java/pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void process() {}
            }
            """)
        .writeFile(
            "src/main/java/pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server;
              public void run() { server.process(); }
            }
            """)
        .writeFile("src/main/java/pkg/Other.java", "package pkg;\npublic class Other {}\n")
        .commit("bootstrap", bootstrap);
    repo.writeFile(
            "src/main/java/pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void process() {}
              public void shutdown() {}
            }
            """)
        .writeFile(
            "src/main/java/pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server;
              public void run() { server.process(); }
              public void stop() { server.shutdown(); }
            }
            """)
        .commit("c1: add shutdown() and call it", c1);
    repo.writeFile(
            "src/main/java/pkg/Server.java",
            """
            package pkg;
            public class Server {
              private boolean active;
              public void process() {}
              public void shutdown() { active = false; }
            }
            """)
        .commit("c2: server-only", c2);
    repo.writeFile(
            "src/main/java/pkg/Other.java",
            "package pkg;\npublic class Other { public void noop() {} }\n")
        .commit("c3: unrelated", c3);
  }

  @Test
  void holdoutScorecardHasTheSameRowsAsTheInSampleOne() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      writeHoldoutFixture(repo);
      Path root = repo.workingDir();
      List<PairMetrics> allPairs = new StructuralGraphBuilder().build(root);
      AnalysisReport report = new RepoScorer().analyze(root);
      List<ClassMetrics> classMetrics = new ClassMetricsCalculator().build(root, allPairs);
      List<Transaction> transactions = new HistoryExtractor().extract(root);

      Scorecard inSample =
          new ScorecardBuilder().build(root, allPairs, report, classMetrics, transactions);
      // floor(0.5 * 4) = 2 → train {bootstrap, c1}; test {c2, c3}: c2 is a Server commit.
      Scorecard holdout =
          new ScorecardBuilder()
              .buildHoldout(
                  root, allPairs, report, classMetrics, TemporalSplit.at(transactions, 0.5));

      assertThat(holdout.entries()).extracting(ScorecardEntry::name)
          .containsExactlyElementsOf(inSample.entries().stream().map(ScorecardEntry::name).toList());
      ScorecardEntry inSampleIdc = entry(inSample, "idc");
      ScorecardEntry holdoutIdc = entry(holdout, "idc");
      assertThat(inSampleIdc.n()).isEqualTo(1);
      assertThat(holdoutIdc.n()).as("c2 is a gated server commit in the test window").isEqualTo(1);
    }
  }

  @Test
  void holdoutRowsComeFromTestWindowServerCommitsOnly() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      writeHoldoutFixture(repo);
      Path root = repo.workingDir();
      List<PairMetrics> allPairs = new StructuralGraphBuilder().build(root);
      AnalysisReport report = new RepoScorer().analyze(root);
      List<ClassMetrics> classMetrics = new ClassMetricsCalculator().build(root, allPairs);
      List<Transaction> transactions = new HistoryExtractor().extract(root);

      Scorecard inSample =
          new ScorecardBuilder().build(root, allPairs, report, classMetrics, transactions);
      // floor(0.8 * 4) = 3 → test window = {c3} only, which never touches Server: the
      // Client→Server pair has no test-window server commit and must not be scored — even
      // though in-sample it is (its history is all in the train window).
      Scorecard holdout =
          new ScorecardBuilder()
              .buildHoldout(
                  root, allPairs, report, classMetrics, TemporalSplit.at(transactions, 0.8));

      assertThat(entry(inSample, "idc").n()).isEqualTo(1);
      assertThat(holdout.entries()).allSatisfy(e -> assertThat(e.n()).isZero());
      assertThat(holdout.entries())
          .allSatisfy(e -> assertThat(e.verdict()).isEqualTo(Verdict.INSUFFICIENT_EVIDENCE));
    }
  }

  @Test
  void holdoutWithoutRetainedGatedCommitsScoresNoRows() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      writeHoldoutFixture(repo);
      Path root = repo.workingDir();
      List<PairMetrics> allPairs = new StructuralGraphBuilder().build(root);
      AnalysisReport full = new RepoScorer().analyze(root);
      // A report built before gated commits were retained (3-arg form) carries none.
      AnalysisReport legacy =
          new AnalysisReport(full.repoPath(), full.historySummary(), full.pairScores());
      List<ClassMetrics> classMetrics = new ClassMetricsCalculator().build(root, allPairs);
      List<Transaction> transactions = new HistoryExtractor().extract(root);

      Scorecard holdout =
          new ScorecardBuilder()
              .buildHoldout(
                  root, allPairs, legacy, classMetrics, TemporalSplit.at(transactions, 0.5));

      assertThat(holdout.entries()).isNotEmpty();
      assertThat(holdout.entries()).allSatisfy(e -> assertThat(e.n()).isZero());
    }
  }

  @Test
  void holdoutCoChangeLabelSourceExcludesCommitsFilterStackWouldHaveDropped() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      Instant c1 = bootstrap.plus(Duration.ofDays(400));
      Instant c2 = c1.plus(Duration.ofDays(10));
      repo.writeFile("src/main/java/pkg/Server.java", "package pkg;\npublic class Server {}\n")
          .commit("bootstrap", bootstrap);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              "package pkg;\npublic class Server { public void shutdown() {} }\n")
          .commit("c1: add shutdown()", c1);
      // A real co-change, but flagged by GeneratedMessageFilter -- FilterStack drops it from
      // `survivors`, so it must never appear in the holdout label's source population, even
      // though HistoryExtractor's raw transaction list still contains it.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              "package pkg;\npublic class Server { public void shutdown() {} public void reset() {} }\n")
          .commit("regenerate bindings", c2);

      Path root = repo.workingDir();
      AnalysisReport report = new RepoScorer().analyze(root);

      List<Transaction> testWindow =
          ScorecardBuilder.testWindowSurvivors(report, c1.minusSeconds(1));

      assertThat(testWindow).extracting(Transaction::message).containsExactly("c1: add shutdown()");
      assertThat(testWindow).noneMatch(t -> t.message().contains("regenerate"));
    }
  }

  @Test
  void boundedHoldoutExcludesLabelsAtOrAfterTestEndExclusive() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      writeHoldoutFixture(repo);
      Path root = repo.workingDir();
      List<PairMetrics> allPairs = new StructuralGraphBuilder().build(root);
      AnalysisReport report = new RepoScorer().analyze(root);
      List<ClassMetrics> classMetrics = new ClassMetricsCalculator().build(root, allPairs);
      List<Transaction> transactions = new HistoryExtractor().extract(root);
      // floor(0.5 * 4) = 2 → cutTime = c2; unbounded test window = {c2, c3} and c2 is a gated
      // Server commit (see holdoutScorecardHasTheSameRowsAsTheInSampleOne, idc n=1). Bounding
      // testEndExclusive to c2 itself excludes c2 (its commitTime is not before c2) and c3
      // (which is even later), leaving no test-window commit at all.
      TemporalSplit split = TemporalSplit.at(transactions, 0.5);
      VolatilityTable trainVolatility = VolatilityTable.estimate(root, split.train());

      Scorecard unbounded =
          new ScorecardBuilder()
              .buildHoldout(root, allPairs, report, classMetrics, split, trainVolatility);
      Scorecard bounded =
          new ScorecardBuilder()
              .buildHoldout(
                  root, allPairs, report, classMetrics, split, trainVolatility,
                  split.cutTime());

      assertThat(entry(unbounded, "idc").n()).isEqualTo(1);
      assertThat(bounded.entries()).allSatisfy(e -> assertThat(e.n()).isZero());
      assertThat(bounded.entries())
          .allSatisfy(e -> assertThat(e.verdict()).isEqualTo(Verdict.INSUFFICIENT_EVIDENCE));
    }
  }

  @Test
  void boundedTestWindowSurvivorsExcludesACommitAtOrAfterTheEndBoundEvenWithinTheHeadlineWindow()
      throws Exception {
    // The degenerate all-or-nothing case above (testGated itself emptied) can't tell "the bound
    // applies to survivors too" apart from "the bound only applies to gated commits" — and the
    // second case is exactly the leak that bounding the survivor list closes: an unbounded survivor list lets a
    // gated commit inside the test window see a client co-change that happens *after* the
    // window closes, as long as it falls inside CoChangeJoiner's forward-looking headline
    // window (14 days). This asserts directly on testWindowSurvivors, the label's own source —
    // its package-private visibility exists exactly so this can be tested without needing an
    // AUC-sized fixture (see its own doc).
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      Instant c1 = bootstrap.plus(Duration.ofDays(400));
      Instant c2 = c1.plus(Duration.ofDays(10)); // gated Server commit, start of test window
      Instant c3 = c2.plus(Duration.ofDays(5)); // Client-only, within the 14-day headline window
      repo.writeFile("src/main/java/pkg/Server.java", "package pkg;\npublic class Server {}\n")
          .commit("bootstrap", bootstrap);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              "package pkg;\npublic class Server { public void shutdown() {} }\n")
          .commit("c1: server-only", c1);
      repo.writeFile(
              "src/main/java/pkg/Client.java",
              "package pkg;\npublic class Client { public void stop() {} }\n")
          .commit("c2: client-only, start of test window", c2);
      repo.writeFile(
              "src/main/java/pkg/Client.java",
              "package pkg;\npublic class Client { public void stop() {} public void restart() {} }\n")
          .commit("c3: client-only, 5 days after c2, past testEndExclusive", c3);

      AnalysisReport report = new RepoScorer().analyze(repo.workingDir());

      List<Transaction> unbounded = ScorecardBuilder.testWindowSurvivors(report, c2);
      List<Transaction> bounded = ScorecardBuilder.testWindowSurvivors(report, c2, c3);

      assertThat(unbounded).extracting(Transaction::message).contains("c3: client-only, 5 days after c2, past testEndExclusive");
      assertThat(bounded)
          .as("bounding testEndExclusive to c3 must exclude c3 itself (commitTime not before "
              + "testEndExclusive), not just cap the gated-commit list")
          .extracting(Transaction::message)
          .doesNotContain("c3: client-only, 5 days after c2, past testEndExclusive");
      assertThat(bounded).extracting(Transaction::message).contains("c2: client-only, start of test window");
    }
  }

  @Test
  void emptyTrainingWindowNeverFabricatesAVerdict() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      Instant c1 = bootstrap.plus(Duration.ofDays(400));
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server;
                public void run() { server.process(); }
              }
              """)
          .commit("bootstrap", bootstrap);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void shutdown() {}
              }
              """)
          .commit("c1", c1);

      Path root = repo.workingDir();
      List<PairMetrics> allPairs = new StructuralGraphBuilder().build(root);
      AnalysisReport report = new RepoScorer().analyze(root);
      List<ClassMetrics> classMetrics = new ClassMetricsCalculator().build(root, allPairs);
      List<Transaction> transactions = new HistoryExtractor().extract(root);
      // floor(0.1 * 2) == 0 -> an empty training window on a 2-commit repo.
      TemporalSplit split = TemporalSplit.at(transactions, 0.1);
      assertThat(split.train()).isEmpty();

      Scorecard holdout =
          new ScorecardBuilder().buildHoldout(root, allPairs, report, classMetrics, split);

      assertThat(holdout.entries()).isNotEmpty();
      for (ScorecardEntry e : holdout.entries()) {
        assertThat(e.n()).as(e.name() + " n").isZero();
        assertThat(e.verdict()).as(e.name() + " verdict").isEqualTo(Verdict.INSUFFICIENT_EVIDENCE);
        assertThat(Double.isNaN(e.auc())).as(e.name() + " auc").isTrue();
      }
    }
  }

  private static ScorecardEntry entry(Scorecard scorecard, String name) {
    return scorecard.entries().stream().filter(e -> name.equals(e.name())).findFirst().orElseThrow();
  }
}
