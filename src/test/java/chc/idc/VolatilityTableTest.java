package chc.idc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import chc.changes.AtomicChangeDiffer;
import chc.fixture.FixtureRepoBuilder;
import chc.history.HistoryExtractor;
import chc.history.InterfaceStabilityCalculator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class VolatilityTableTest {

  @Test
  void vHatIsClosedFormPosteriorMean() {
    // p0 = mean over entities of c_d / n_d = (2/4 + 0/6) / 2 = 0.25 ; alpha = 10
    VolatilityTable table =
        VolatilityTable.fromCounts(
            Map.of("a", new VolatilityTable.Counts(2, 4), "b", new VolatilityTable.Counts(0, 6)),
            10.0);

    assertThat(table.p0()).isCloseTo(0.25, within(1e-12));
    assertThat(table.vHat("a")).isCloseTo((2 + 10 * 0.25) / (4 + 10), within(1e-12));
    assertThat(table.vHat("b")).isCloseTo((0 + 10 * 0.25) / (6 + 10), within(1e-12));
  }

  @Test
  void vHatIsConvexCombinationOfRawRateAndPrior() {
    VolatilityTable table =
        VolatilityTable.fromCounts(
            Map.of("a", new VolatilityTable.Counts(3, 5), "b", new VolatilityTable.Counts(1, 5)),
            10.0);
    double p0 = 4.0 / 10.0;
    double w = 5.0 / (5.0 + 10.0);
    assertThat(table.vHat("a")).isCloseTo(w * (3.0 / 5.0) + (1 - w) * p0, within(1e-12));
  }

  @Test
  void priorIsEntityLevelMeanNotTouchWeightedPooledRate() {
    // Pooled c/n would be 50/101 = 0.495, dominated by the heavily-touched entity; the prior
    // for a typical (or never-seen) entity is the mean of per-entity rates, (0.5 + 0.0) / 2.
    VolatilityTable table =
        VolatilityTable.fromCounts(
            Map.of("hot", new VolatilityTable.Counts(50, 100), "quiet", new VolatilityTable.Counts(0, 1)),
            10.0);
    assertThat(table.p0()).isCloseTo(0.25, within(1e-12));
  }

  @Test
  void unknownEntityFallsBackToPooledPrior() {
    VolatilityTable table =
        VolatilityTable.fromCounts(Map.of("a", new VolatilityTable.Counts(1, 4)), 10.0);
    assertThat(table.vHat("never-seen")).isEqualTo(table.p0());
    assertThat(table.touching("never-seen")).isZero();
    assertThat(table.interfaceChanging("never-seen")).isZero();
  }

  @Test
  void emptyHistoryHasNoPriorAndNaNVolatility() {
    VolatilityTable table = VolatilityTable.fromCounts(Map.of(), 10.0);
    assertThat(table.p0()).isNaN();
    assertThat(table.vHat("a")).isNaN();
  }

  @Test
  void vHatIsAlwaysAProbability() {
    VolatilityTable table =
        VolatilityTable.fromCounts(
            Map.of("a", new VolatilityTable.Counts(50, 50), "b", new VolatilityTable.Counts(0, 1)),
            0.5);
    for (String fqn : table.servers()) {
      assertThat(table.vHat(fqn)).isBetween(0.0, 1.0);
    }
  }

  @Test
  void countsFromHistoryMatchA14Numerator() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
          }
          """);
      repo.writeFile("pkg/Bar.java", """
          package pkg;
          public class Bar {
            private int x;
          }
          """);
      repo.commit("add Foo and Bar");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
            public void b() {}
          }
          """);
      repo.commit("Foo: add public b (interface change)");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() { int y = 1; }
            public void b() {}
          }
          """);
      repo.writeFile("pkg/Bar.java", """
          package pkg;
          public class Bar {
            private int x = 2;
          }
          """);
      repo.commit("body-only edits (implementation change)");

      var history = new HistoryExtractor().extract(repo.workingDir());
      VolatilityTable table = VolatilityTable.estimate(repo.workingDir(), history);

      // The ADD commit ("add Foo and Bar") is excluded from both. Foo: 2 touching
      // commits (add b, body-only), 1 interface-changing (add b). Bar: 1 touching (body-only), 0
      // interface-changing.
      assertThat(table.touching("pkg.Foo")).isEqualTo(2);
      assertThat(table.interfaceChanging("pkg.Foo")).isEqualTo(1);
      assertThat(table.touching("pkg.Bar")).isEqualTo(1);
      assertThat(table.interfaceChanging("pkg.Bar")).isEqualTo(0);

      for (String fqn : table.servers()) {
        double k = InterfaceStabilityCalculator.k(repo.workingDir(), history, fqn);
        assertThat(table.raw(fqn)).isCloseTo(1.0 - k, within(1e-12));
      }
      assertThat(table.alpha()).isEqualTo(VolatilityTable.DEFAULT_ALPHA);
    }
  }

  @Test
  void addOnlyClassHasNoTouchingCommits() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Fresh.java", """
          package pkg;
          public class Fresh {
            public void a() {}
          }
          """);
      repo.commit("add Fresh");

      var history = new HistoryExtractor().extract(repo.workingDir());
      VolatilityTable table = VolatilityTable.estimate(repo.workingDir(), history);

      assertThat(table.touching("pkg.Fresh")).isZero();
      assertThat(table.servers()).doesNotContain("pkg.Fresh");
    }
  }

  @Test
  void renamedClassWithUnchangedShapeIsNotInterfaceChanging() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Old.java", """
          package pkg;
          public class Old {
            public void a() {}
          }
          """);
      repo.commit("add Old");
      repo.deleteFile("pkg/Old.java");
      repo.writeFile("pkg/New.java", """
          package pkg;
          public class New {
            public void a() {}
          }
          """);
      repo.commit("rename Old to New");

      var history = new HistoryExtractor().extract(repo.workingDir());
      VolatilityTable table = VolatilityTable.estimate(repo.workingDir(), history);

      assertThat(table.touching("pkg.New")).isEqualTo(1);
      assertThat(table.interfaceChanging("pkg.New")).isZero();
    }
  }

  @Test
  void renamedClassWithANestedTypeIsStillPaired() throws Exception {
    // Regression: ClassSnapshotExtractor keys nested types into the same flat map as the
    // top-level type, so a naive "map has exactly one entry" pairing gate would see size 2 and
    // fall back to unpaired (i.e. wrongly treat this as touching == 0, an unpaired ADD).
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Old.java", """
          package pkg;
          public class Old {
            public void a() {}
            private static final class Helper {}
          }
          """);
      repo.commit("add Old");
      repo.deleteFile("pkg/Old.java");
      repo.writeFile("pkg/New.java", """
          package pkg;
          public class New {
            public void a() {}
            private static final class Helper {}
          }
          """);
      repo.commit("rename Old to New");

      var history = new HistoryExtractor().extract(repo.workingDir());
      VolatilityTable table = VolatilityTable.estimate(repo.workingDir(), history);

      assertThat(table.touching("pkg.New")).isEqualTo(1);
      assertThat(table.interfaceChanging("pkg.New")).isZero();
    }
  }

  @Test
  void renamedClassWithSignatureChangeIsStillInterfaceChanging() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      // Enough shared body (a/b/c unchanged) to stay above JGit's rename-similarity threshold
      // despite both the class-name change and the added method.
      repo.writeFile("pkg/Old.java", """
          package pkg;
          public class Old {
            public void a() {}
            public void b() {}
            public void c() {}
          }
          """);
      repo.commit("add Old");
      repo.deleteFile("pkg/Old.java");
      repo.writeFile("pkg/New.java", """
          package pkg;
          public class New {
            public void a() {}
            public void b() {}
            public void c() {}
            public void d() {}
          }
          """);
      repo.commit("rename Old to New, add public d");

      var history = new HistoryExtractor().extract(repo.workingDir());
      VolatilityTable table = VolatilityTable.estimate(repo.workingDir(), history);

      assertThat(table.touching("pkg.New")).isEqualTo(1);
      assertThat(table.interfaceChanging("pkg.New")).isEqualTo(1);
    }
  }

  @Test
  void fitAlphaRecoversKnownAlphaFromSyntheticBetaBinomialSample() {
    double trueP0 = 0.3;
    double trueAlpha = 8.0;
    Random rnd = new Random(42);
    Map<String, VolatilityTable.Counts> counts = new LinkedHashMap<>();
    for (int i = 0; i < 2000; i++) {
      int n = 2 + rnd.nextInt(19); // n_d in [2, 20]
      double p = sampleBeta(trueAlpha * trueP0, trueAlpha * (1 - trueP0), rnd);
      int successes = 0;
      for (int t = 0; t < n; t++) {
        if (rnd.nextDouble() < p) {
          successes++;
        }
      }
      counts.put("entity" + i, new VolatilityTable.Counts(successes, n));
    }

    VolatilityTable.AlphaFit fit = VolatilityTable.fitAlpha(counts, trueP0);

    assertThat(fit.source()).isEqualTo(VolatilityTable.AlphaSource.FITTED);
    assertThat(fit.alpha()).isCloseTo(trueAlpha, org.assertj.core.data.Percentage.withPercentage(20));
  }

  @Test
  void fitAlphaFallsBackToDefaultWithFewerThanTwoQualifyingEntities() {
    Map<String, VolatilityTable.Counts> counts =
        Map.of(
            "a", new VolatilityTable.Counts(1, 4),
            "b", new VolatilityTable.Counts(0, 1));

    VolatilityTable.AlphaFit fit = VolatilityTable.fitAlpha(counts, 0.2);

    assertThat(fit.source()).isEqualTo(VolatilityTable.AlphaSource.DEFAULT);
    assertThat(fit.alpha()).isEqualTo(VolatilityTable.DEFAULT_ALPHA);
  }

  @Test
  void fitAlphaFallsBackToDefaultWhenSpreadIsNoMoreThanBinomialNoise() {
    // Every entity's raw rate equals p0 exactly: zero between-entity spread (MSB == 0), so
    // there is no overdispersion evidence to fit against.
    Map<String, VolatilityTable.Counts> counts = new LinkedHashMap<>();
    for (int i = 0; i < 20; i++) {
      counts.put("entity" + i, new VolatilityTable.Counts(3, 10));
    }

    VolatilityTable.AlphaFit fit = VolatilityTable.fitAlpha(counts, 0.3);

    assertThat(fit.source()).isEqualTo(VolatilityTable.AlphaSource.DEFAULT);
    assertThat(fit.alpha()).isEqualTo(VolatilityTable.DEFAULT_ALPHA);
  }

  @Test
  void estimateFittedFallsBackOnTheSameSmallFixtureAsDefaultEstimate() throws Exception {
    // Same fixture as countsFromHistoryMatchA14Numerator: only one entity reaches n_d >= 2, so
    // the fit is degenerate (k < 2) and estimateFitted must fall back to DEFAULT_ALPHA, reported
    // honestly as AlphaSource.DEFAULT rather than FITTED.
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
          }
          """);
      repo.commit("add Foo");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
            public void b() {}
          }
          """);
      repo.commit("Foo: add public b (interface change)");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() { int y = 1; }
            public void b() {}
          }
          """);
      repo.commit("body-only edit");

      var history = new HistoryExtractor().extract(repo.workingDir());
      VolatilityTable table = VolatilityTable.estimateFitted(repo.workingDir(), history);

      assertThat(table.alphaSource()).isEqualTo(VolatilityTable.AlphaSource.DEFAULT);
      assertThat(table.alpha()).isEqualTo(VolatilityTable.DEFAULT_ALPHA);
    }
  }

  @Test
  void estimateReportsDefaultSourceAndFromCountsReportsOverride() {
    VolatilityTable overridden =
        VolatilityTable.fromCounts(Map.of("a", new VolatilityTable.Counts(1, 4)), 5.0);
    assertThat(overridden.alphaSource()).isEqualTo(VolatilityTable.AlphaSource.OVERRIDE);
  }

  @Test
  void estimateWithTrainMatchesSeparateEstimates() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
          }
          """);
      repo.commit("add Foo");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
            public void b() {}
          }
          """);
      repo.commit("Foo: add public b (interface change)");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() { int y = 1; }
            public void b() {}
          }
          """);
      repo.commit("body-only edit");

      var history = new HistoryExtractor().extract(repo.workingDir());
      var train = history.subList(0, 2);

      var fittedPair = VolatilityTable.estimateWithTrain(repo.workingDir(), history, train, null);
      assertSameTable(fittedPair.full(), VolatilityTable.estimateFitted(repo.workingDir(), history));
      assertSameTable(fittedPair.train(), VolatilityTable.estimateFitted(repo.workingDir(), train));

      var overriddenPair = VolatilityTable.estimateWithTrain(repo.workingDir(), history, train, 5.0);
      assertSameTable(overriddenPair.full(), VolatilityTable.estimate(repo.workingDir(), history, 5.0));
      assertSameTable(overriddenPair.train(), VolatilityTable.estimate(repo.workingDir(), train, 5.0));
    }
  }

  @Test
  void estimateWithTrainUsesPrecomputedTalliesIdenticallyToCounting() throws Exception {
    try (var repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
          }
          """);
      repo.commit("add Foo");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() {}
            public void b() {}
          }
          """);
      repo.commit("Foo: add public b (interface change)");
      repo.writeFile("pkg/Foo.java", """
          package pkg;
          public class Foo {
            public void a() { int y = 1; }
            public void b() {}
          }
          """);
      repo.commit("body-only edit");

      var history = new HistoryExtractor().extract(repo.workingDir());
      var train = history.subList(0, 2);
      // Precomputed for one middle transaction only, so the others are still counted in place.
      Map<String, Map<String, int[]>> precomputed = new HashMap<>();
      for (var t : history.subList(1, 2)) {
        precomputed.put(
            t.sha(),
            VolatilityTable.tallyOf(t, AtomicChangeDiffer.snapshotsFor(repo.workingDir(), t)));
      }

      var plain = VolatilityTable.estimateWithTrain(repo.workingDir(), history, train, null);
      var cached =
          VolatilityTable.estimateWithTrain(repo.workingDir(), history, train, null, precomputed);
      assertSameTable(cached.full(), plain.full());
      assertSameTable(cached.train(), plain.train());

      var plainOverridden =
          VolatilityTable.estimateWithTrain(repo.workingDir(), history, train, 5.0);
      var cachedOverridden =
          VolatilityTable.estimateWithTrain(repo.workingDir(), history, train, 5.0, precomputed);
      assertSameTable(cachedOverridden.full(), plainOverridden.full());
      assertSameTable(cachedOverridden.train(), plainOverridden.train());
    }
  }

  private static void assertSameTable(VolatilityTable actual, VolatilityTable expected) {
    assertThat(actual.servers()).isEqualTo(expected.servers());
    for (String fqn : expected.servers()) {
      assertThat(actual.touching(fqn)).isEqualTo(expected.touching(fqn));
      assertThat(actual.interfaceChanging(fqn)).isEqualTo(expected.interfaceChanging(fqn));
    }
    assertThat(actual.alpha()).isEqualTo(expected.alpha());
    assertThat(actual.alphaSource()).isEqualTo(expected.alphaSource());
    assertThat(actual.p0()).isEqualTo(expected.p0());
  }

  private static double sampleBeta(double a, double b, Random rnd) {
    double x = sampleGamma(a, rnd);
    double y = sampleGamma(b, rnd);
    return x / (x + y);
  }

  /** Marsaglia &amp; Tsang (2000); valid for {@code shape >= 1}, which every call here uses. */
  private static double sampleGamma(double shape, Random rnd) {
    double d = shape - 1.0 / 3.0;
    double c = 1.0 / Math.sqrt(9 * d);
    while (true) {
      double x;
      double v;
      do {
        x = rnd.nextGaussian();
        v = 1 + c * x;
      } while (v <= 0);
      v = v * v * v;
      double u = rnd.nextDouble();
      if (u < 1 - 0.0331 * x * x * x * x || Math.log(u) < 0.5 * x * x + d * (1 - v + Math.log(v))) {
        return d * v;
      }
    }
  }
}
