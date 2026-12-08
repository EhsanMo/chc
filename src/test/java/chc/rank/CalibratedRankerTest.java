package chc.rank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import chc.structure.PairMetrics;
import chc.structure.StructuralFixture;
import chc.structure.StructuralGraphBuilder;
import chc.validate.TemporalSplit;
import chc.validate.Verdict;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Hand-computed check of {@link CalibratedRanker}'s percentile/tie/direction/score math, against
 * a real {@link StructuralGraphBuilder} snapshot (the ranker reads the current structural
 * graph, not history) so {@code clientMethodCount}/{@code usedApiSurfaceSize} come from the same
 * code {@code chc.validate.ScorecardBuilder} scores. Static server methods, called without any
 * field/param/local declaration of the server type, keep the used-API-surface count to exactly
 * one entry per distinct call — see {@link StructuralGraphBuilder}'s per-callable "param:"/
 * "field:" bookkeeping, which a declared reference would otherwise add to.
 */
class CalibratedRankerTest {

  private static final TemporalSplit.Summary HOLDOUT =
      new TemporalSplit.Summary(0.7, Instant.parse("2021-06-01T00:00:00Z"), 40, 20);

  private static Optional<PairMetrics> pair(List<PairMetrics> all, String client, String server) {
    return all.stream()
        .filter(p -> p.key().client().equals(client) && p.key().server().equals(server))
        .findFirst();
  }

  /**
   * cocc unused (NO_SIGNAL); clientMethodCount used, direction +1 (higher ranks higher);
   * usedApiSurfaceSize used, direction -1 (lower ranks higher).
   */
  private static CalibrationCard threeCandidateCard() {
    return new CalibrationCard(
        List.of(
            new CalibrationCard.CandidateRow(
                "cocc", 0.51, 1, Verdict.NO_SIGNAL, 40, false, "holdout verdict NO_SIGNAL"),
            new CalibrationCard.CandidateRow(
                "clientMethodCount", 0.7, 1, Verdict.PREDICTIVE, 40, true, null),
            new CalibrationCard.CandidateRow(
                "usedApiSurfaceSize", 0.35, -1, Verdict.PREDICTIVE, 40, true, null)),
        List.of(),
        RankStatus.RANKED,
        "test rule",
        "test label",
        HOLDOUT);
  }

  @Test
  void tinyThreePairExampleMatchesHandComputedPercentilesScoreAndOrder(@TempDir Path tempDir)
      throws IOException {
    // clientMethodCount: A=2, B=3, C=5 (no ties). usedApiSurfaceSize: A=1, B=2, C=2 (B/C tied).
    StructuralFixture.create(tempDir)
        .write("pkg/ServerA.java", "package pkg; public class ServerA { public static void a1() {} }")
        .write(
            "pkg/ClientA.java",
            """
            package pkg;
            public class ClientA {
              public void run() { ServerA.a1(); }
              public void noop() {}
            }
            """)
        .write(
            "pkg/ServerB.java",
            "package pkg; public class ServerB { public static void b1() {} public static void b2() {} }")
        .write(
            "pkg/ClientB.java",
            """
            package pkg;
            public class ClientB {
              public void run() { ServerB.b1(); ServerB.b2(); }
              public void step2() {}
              public void step3() {}
            }
            """)
        .write(
            "pkg/ServerC.java",
            "package pkg; public class ServerC { public static void c1() {} public static void c2() {} }")
        .write(
            "pkg/ClientC.java",
            """
            package pkg;
            public class ClientC {
              public void run() { ServerC.c1(); ServerC.c2(); }
              public void m2() {}
              public void m3() {}
              public void m4() {}
              public void m5() {}
            }
            """);

    List<PairMetrics> all = new StructuralGraphBuilder().build(tempDir);
    PairMetrics a = pair(all, "pkg.ClientA", "pkg.ServerA").orElseThrow();
    PairMetrics b = pair(all, "pkg.ClientB", "pkg.ServerB").orElseThrow();
    PairMetrics c = pair(all, "pkg.ClientC", "pkg.ServerC").orElseThrow();
    assertThat(a.clientMethodCount()).isEqualTo(2);
    assertThat(a.usedApiSurface()).hasSize(1);
    assertThat(b.clientMethodCount()).isEqualTo(3);
    assertThat(b.usedApiSurface()).hasSize(2);
    assertThat(c.clientMethodCount()).isEqualTo(5);
    assertThat(c.usedApiSurface()).hasSize(2);

    Ranking ranking = new CalibratedRanker().rank(List.of(a, b, c), threeCandidateCard());

    assertThat(ranking.status()).isEqualTo(RankStatus.RANKED);
    assertThat(ranking.usedMetrics()).containsExactly("clientMethodCount", "usedApiSurfaceSize");
    assertThat(ranking.clientLevelMetrics()).containsExactly("clientMethodCount");
    assertThat(ranking.rows()).hasSize(3);

    // hand-computed: percentile = (avgRank - 1) / (n - 1), flipped for usedApiSurfaceSize
    // (direction -1).
    //   clientMethodCount  [2,3,5]     -> ranks [1,2,3]     -> pct [0.0, 0.5, 1.0]
    //   usedApiSurfaceSize [1,2,2]     -> ranks [1,2.5,2.5] -> raw pct [0.0,0.75,0.75]
    //                                                          flipped [1.0,0.25,0.25]
    //   score = mean(pct) -> A=0.5, B=0.375, C=0.625
    Ranking.Row rowC = ranking.rows().get(0);
    Ranking.Row rowA = ranking.rows().get(1);
    Ranking.Row rowB = ranking.rows().get(2);

    assertThat(rowC.client()).isEqualTo("pkg.ClientC");
    assertThat(rowC.server()).isEqualTo("pkg.ServerC");
    assertThat(rowC.pooledRank()).isEqualTo(1);
    // each client here has exactly one pair, so within-client rank is trivially 1 of 1.
    assertThat(rowC.withinClientRank()).isEqualTo(1);
    assertThat(rowC.clientPairs()).isEqualTo(1);
    assertThat(rowC.score()).isCloseTo(0.625, within(1e-9));
    assertThat(rowC.metrics().get("clientMethodCount").raw()).isEqualTo(5.0);
    assertThat(rowC.metrics().get("clientMethodCount").percentile()).isCloseTo(1.0, within(1e-9));
    assertThat(rowC.metrics().get("usedApiSurfaceSize").raw()).isEqualTo(2.0);
    assertThat(rowC.metrics().get("usedApiSurfaceSize").percentile()).isCloseTo(0.25, within(1e-9));

    assertThat(rowA.client()).isEqualTo("pkg.ClientA");
    assertThat(rowA.pooledRank()).isEqualTo(2);
    assertThat(rowA.score()).isCloseTo(0.5, within(1e-9));
    assertThat(rowA.metrics().get("clientMethodCount").percentile()).isCloseTo(0.0, within(1e-9));
    assertThat(rowA.metrics().get("usedApiSurfaceSize").percentile()).isCloseTo(1.0, within(1e-9));

    assertThat(rowB.client()).isEqualTo("pkg.ClientB");
    assertThat(rowB.pooledRank()).isEqualTo(3);
    assertThat(rowB.score()).isCloseTo(0.375, within(1e-9));
    assertThat(rowB.metrics().get("usedApiSurfaceSize").percentile()).isCloseTo(0.25, within(1e-9));
  }

  @Test
  void tiedScoresBreakDeterministicallyByClientThenServer(@TempDir Path tempDir) throws IOException {
    // One client, two servers: clientMethodCount is a per-client value, so both pairs get the
    // identical raw value and so the identical (tied, average-rank) percentile and score. The
    // sort must then break the tie on (client, server), not on input order.
    var single =
        new CalibrationCard(
            List.of(
                new CalibrationCard.CandidateRow(
                    "clientMethodCount", 0.7, 1, Verdict.PREDICTIVE, 40, true, null)),
            List.of(),
            RankStatus.RANKED,
            "rule",
            "label",
            HOLDOUT);

    StructuralFixture.create(tempDir)
        .write("pkg/ServerX.java", "package pkg; public class ServerX { public static void x() {} }")
        .write("pkg/ServerY.java", "package pkg; public class ServerY { public static void y() {} }")
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              public void toX() { ServerX.x(); }
              public void toY() { ServerY.y(); }
            }
            """);
    List<PairMetrics> all = new StructuralGraphBuilder().build(tempDir);
    PairMetrics toY = pair(all, "pkg.Client", "pkg.ServerY").orElseThrow();
    PairMetrics toX = pair(all, "pkg.Client", "pkg.ServerX").orElseThrow();
    // reversed order on purpose: the sort, not input order, must decide pooledRank.
    List<PairMetrics> pairs = List.of(toY, toX);

    Ranking ranking = new CalibratedRanker().rank(pairs, single);

    assertThat(ranking.rows()).hasSize(2);
    assertThat(ranking.rows().get(0).server()).isEqualTo("pkg.ServerX");
    assertThat(ranking.rows().get(0).pooledRank()).isEqualTo(1);
    assertThat(ranking.rows().get(1).server()).isEqualTo("pkg.ServerY");
    assertThat(ranking.rows().get(1).pooledRank()).isEqualTo(2);

    // clientMethodCount is the only used candidate and is constant within one client, so both
    // pairs get the same score and the within-client rank shares the tie at 1 instead of a
    // sequential order fabricated from the server name.
    assertThat(ranking.clientLevelMetrics()).containsExactly("clientMethodCount");
    assertThat(ranking.rows().get(0).withinClientRank()).isEqualTo(1);
    assertThat(ranking.rows().get(0).clientPairs()).isEqualTo(2);
    assertThat(ranking.rows().get(1).withinClientRank()).isEqualTo(1);
    assertThat(ranking.rows().get(1).clientPairs()).isEqualTo(2);
  }

  @Test
  void directionMinusOneFlipsThePercentileSoTheHighestRawValueGetsZero(@TempDir Path tempDir)
      throws IOException {
    // Single candidate, direction -1: the raw ranking inverts, so the highest raw
    // clientMethodCount (C=5) gets percentile 0.0 and sorts last instead of first.
    var directionMinusOneCard =
        new CalibrationCard(
            List.of(
                new CalibrationCard.CandidateRow(
                    "clientMethodCount", 0.7, -1, Verdict.PREDICTIVE, 40, true, null)),
            List.of(),
            RankStatus.RANKED,
            "rule",
            "label",
            HOLDOUT);

    StructuralFixture.create(tempDir)
        .write("pkg/ServerA.java", "package pkg; public class ServerA { public static void a1() {} }")
        .write(
            "pkg/ClientA.java",
            """
            package pkg;
            public class ClientA {
              public void run() { ServerA.a1(); }
              public void noop() {}
            }
            """)
        .write(
            "pkg/ServerB.java",
            "package pkg; public class ServerB { public static void b1() {} public static void b2() {} }")
        .write(
            "pkg/ClientB.java",
            """
            package pkg;
            public class ClientB {
              public void run() { ServerB.b1(); ServerB.b2(); }
              public void step2() {}
              public void step3() {}
            }
            """)
        .write(
            "pkg/ServerC.java",
            "package pkg; public class ServerC { public static void c1() {} public static void c2() {} }")
        .write(
            "pkg/ClientC.java",
            """
            package pkg;
            public class ClientC {
              public void run() { ServerC.c1(); ServerC.c2(); }
              public void m2() {}
              public void m3() {}
              public void m4() {}
              public void m5() {}
            }
            """);

    List<PairMetrics> all = new StructuralGraphBuilder().build(tempDir);
    PairMetrics a = pair(all, "pkg.ClientA", "pkg.ServerA").orElseThrow();
    PairMetrics b = pair(all, "pkg.ClientB", "pkg.ServerB").orElseThrow();
    PairMetrics c = pair(all, "pkg.ClientC", "pkg.ServerC").orElseThrow();
    assertThat(a.clientMethodCount()).isEqualTo(2);
    assertThat(b.clientMethodCount()).isEqualTo(3);
    assertThat(c.clientMethodCount()).isEqualTo(5);

    Ranking ranking = new CalibratedRanker().rank(List.of(a, b, c), directionMinusOneCard);

    assertThat(ranking.rows()).hasSize(3);
    // raw ranks [1,2,3] for A,B,C -> raw pct [0.0,0.5,1.0] -> flipped [1.0,0.5,0.0]
    Ranking.Row first = ranking.rows().get(0);
    Ranking.Row last = ranking.rows().get(2);
    assertThat(first.client()).isEqualTo("pkg.ClientA");
    assertThat(first.pooledRank()).isEqualTo(1);
    assertThat(first.metrics().get("clientMethodCount").raw()).isEqualTo(2.0);
    assertThat(first.metrics().get("clientMethodCount").percentile()).isCloseTo(1.0, within(1e-9));
    assertThat(last.client()).isEqualTo("pkg.ClientC");
    assertThat(last.pooledRank()).isEqualTo(3);
    assertThat(last.metrics().get("clientMethodCount").raw()).isEqualTo(5.0);
    assertThat(last.metrics().get("clientMethodCount").percentile()).isCloseTo(0.0, within(1e-9));
  }

  @Test
  void refusedCardProducesAnEmptyRefusedRanking() {
    CalibrationCard refused =
        new CalibrationCard(List.of(), List.of(), RankStatus.REFUSED, "rule", "label", HOLDOUT);

    Ranking ranking = new CalibratedRanker().rank(List.of(), refused);

    assertThat(ranking.status()).isEqualTo(RankStatus.REFUSED);
    assertThat(ranking.usedMetrics()).isEmpty();
    assertThat(ranking.clientLevelMetrics()).isEmpty();
    assertThat(ranking.rows()).isEmpty();
  }

  @Test
  void withinClientRankSharesTiesAndClientPairsCountsThatClientsPairs(@TempDir Path tempDir)
      throws IOException {
    // Two clients. ClientA's three pairs use usedApiSurfaceSize 1, 1, 3 (first and second tied); ClientB's
    // two pairs use 2, 4. Single-candidate card (direction -1) keeps the score equal to the
    // (flipped) usedApiSurfaceSize percentile, so the tie is easy to hand-verify and isolated
    // from clientMethodCount's per-client constant shift.
    var usedApiSurfaceOnly =
        new CalibrationCard(
            List.of(
                new CalibrationCard.CandidateRow(
                    "usedApiSurfaceSize", 0.35, -1, Verdict.PREDICTIVE, 40, true, null)),
            List.of(),
            RankStatus.RANKED,
            "rule",
            "label",
            HOLDOUT);

    StructuralFixture.create(tempDir)
        .write("pkg/ServerA1.java", "package pkg; public class ServerA1 { public static void a1() {} }")
        .write("pkg/ServerA2.java", "package pkg; public class ServerA2 { public static void a2() {} }")
        .write(
            "pkg/ServerA3.java",
            "package pkg; public class ServerA3 { public static void b1() {} public static void b2() {} public static void b3() {} }")
        .write(
            "pkg/ClientA.java",
            """
            package pkg;
            public class ClientA {
              public void toA1() { ServerA1.a1(); }
              public void toA2() { ServerA2.a2(); }
              public void toA3() { ServerA3.b1(); ServerA3.b2(); ServerA3.b3(); }
            }
            """)
        .write(
            "pkg/ServerB1.java",
            "package pkg; public class ServerB1 { public static void x1() {} public static void x2() {} }")
        .write(
            "pkg/ServerB2.java",
            "package pkg; public class ServerB2 { public static void y1() {} public static void y2() {} "
                + "public static void y3() {} public static void y4() {} }")
        .write(
            "pkg/ClientB.java",
            """
            package pkg;
            public class ClientB {
              public void toB1() { ServerB1.x1(); ServerB1.x2(); }
              public void toB2() { ServerB2.y1(); ServerB2.y2(); ServerB2.y3(); ServerB2.y4(); }
            }
            """);

    List<PairMetrics> all = new StructuralGraphBuilder().build(tempDir);
    PairMetrics a1 = pair(all, "pkg.ClientA", "pkg.ServerA1").orElseThrow();
    PairMetrics a2 = pair(all, "pkg.ClientA", "pkg.ServerA2").orElseThrow();
    PairMetrics a3 = pair(all, "pkg.ClientA", "pkg.ServerA3").orElseThrow();
    PairMetrics b1 = pair(all, "pkg.ClientB", "pkg.ServerB1").orElseThrow();
    PairMetrics b2 = pair(all, "pkg.ClientB", "pkg.ServerB2").orElseThrow();
    assertThat(a1.usedApiSurface()).hasSize(1);
    assertThat(a2.usedApiSurface()).hasSize(1);
    assertThat(a3.usedApiSurface()).hasSize(3);
    assertThat(b1.usedApiSurface()).hasSize(2);
    assertThat(b2.usedApiSurface()).hasSize(4);

    Ranking ranking =
        new CalibratedRanker().rank(List.of(a1, a2, a3, b1, b2), usedApiSurfaceOnly);
    assertThat(ranking.rows()).hasSize(5);

    var byServer =
        ranking.rows().stream()
            .collect(java.util.stream.Collectors.toMap(Ranking.Row::server, r -> r));

    // raw [1,1,3,2,4] -> avg ranks [1.5,1.5,4,3,5] -> pct (r-1)/4 -> [.125,.125,.75,.5,1.0]
    // flipped (direction -1) -> [.875,.875,.25,.5,0.0] == score (single candidate)
    assertThat(byServer.get("pkg.ServerA1").withinClientRank()).isEqualTo(1);
    assertThat(byServer.get("pkg.ServerA1").clientPairs()).isEqualTo(3);
    assertThat(byServer.get("pkg.ServerA2").withinClientRank()).isEqualTo(1);
    assertThat(byServer.get("pkg.ServerA2").clientPairs()).isEqualTo(3);
    // The third pair is strictly lower-scored than the tied first and second, so competition ranking skips rank 2.
    assertThat(byServer.get("pkg.ServerA3").withinClientRank()).isEqualTo(3);
    assertThat(byServer.get("pkg.ServerA3").clientPairs()).isEqualTo(3);

    assertThat(byServer.get("pkg.ServerB1").withinClientRank()).isEqualTo(1);
    assertThat(byServer.get("pkg.ServerB1").clientPairs()).isEqualTo(2);
    assertThat(byServer.get("pkg.ServerB2").withinClientRank()).isEqualTo(2);
    assertThat(byServer.get("pkg.ServerB2").clientPairs()).isEqualTo(2);
  }
}
