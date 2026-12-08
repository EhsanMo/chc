package chc.score;

import static org.assertj.core.api.Assertions.assertThat;

import chc.fixture.FixtureRepoBuilder;
import chc.propagation.CommitClassification;
import chc.propagation.PropagationMatrix;
import chc.propagation.Visibility;
import chc.structure.PairKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RepoScorerTest {

  private final RepoScorer scorer = new RepoScorer();

  private static Optional<PairScore> pair(List<PairScore> scores, String client, String server) {
    return scores.stream().filter(s -> s.key().equals(new PairKey(client, server))).findFirst();
  }

  @Test
  void scoresFilteredHistoryAndNeverDropsAZeroEvidencePair() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant edgeCommit = Instant.parse("2020-01-01T00:00:00Z");
      Instant hiddenCommit = edgeCommit.plus(Duration.ofDays(400));
      Instant exposingCommit = hiddenCommit.plus(Duration.ofDays(1));

      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server = new Server();
                public void go() { server.m(); }
              }
              """)
          .writeFile(
              "src/main/java/pkg/Other.java",
              """
              package pkg;
              public class Other {
                public void noop() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/OtherClient.java",
              """
              package pkg;
              public class OtherClient {
                private Other other = new Other();
                public void go() { other.noop(); }
              }
              """)
          .commit("establish structural edges", edgeCommit);

      // HIDDEN, not co-changed the same day -> TN.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
                public void hidden() {}
              }
              """)
          .commit("add unused Server.hidden()", hiddenCommit);

      // EXPOSING, client co-changed in the same commit -> TP.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() { System.out.println("changed"); }
                public void hidden() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server = new Server();
                public void go() { server.m(); System.out.println("reacted"); }
              }
              """)
          .commit("change Server.m() and react in Client", exposingCommit);

      AnalysisReport report = scorer.analyze(repo.workingDir());

      Optional<PairScore> scored = pair(report.pairScores(), "pkg.Client", "pkg.Server");
      assertThat(scored).isPresent();
      PropagationMatrix atZero = scored.get().matrices().get(Duration.ZERO);
      assertThat(atZero.tn()).isEqualTo(1);
      assertThat(atZero.tp()).isEqualTo(1);
      assertThat(atZero.total()).isEqualTo(2);

      // Other/OtherClient: uses() is true structurally, but no surviving transaction ever
      // touches Other after the (first-year-dropped) edge commit -> present, all-zero, not
      // dropped from the report.
      Optional<PairScore> untouched = pair(report.pairScores(), "pkg.OtherClient", "pkg.Other");
      assertThat(untouched).isPresent();
      assertThat(untouched.get().matrices().get(Duration.ZERO).total()).isZero();
    }
  }

  @Test
  void gatesScoringToCommitsAfterEdgeBirthAndReportsIndependentChangeFrequency() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant t0 = Instant.parse("2020-01-01T00:00:00Z");
      Instant preEdgeServerChange = t0.plus(Duration.ofDays(400));
      Instant edgeCommit = preEdgeServerChange.plus(Duration.ofDays(1));
      Instant postEdgeServerChange = edgeCommit.plus(Duration.ofDays(1));

      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
              }
              """)
          .commit("establish Server and Client, no edge yet", t0);

      // Server-only change, BEFORE Client ever references Server -> must NOT count toward N
      // once the edge-birth gate applies (it would have been a TN before edge-birth gating existed).
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
                public void unusedBeforeEdge() {}
              }
              """)
          .commit("change Server before the edge exists", preEdgeServerChange);

      // Edge birth: Client starts referencing Server.
      repo.writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server = new Server();
              }
              """)
          .commit("Client starts using Server", edgeCommit);

      // Server-only change, AFTER the edge -> counts toward N as before.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
                public void unusedBeforeEdge() {}
                public void postEdge() {}
              }
              """)
          .commit("change Server after the edge", postEdgeServerChange);

      AnalysisReport report = scorer.analyze(repo.workingDir());
      PairScore scored = pair(report.pairScores(), "pkg.Client", "pkg.Server").orElseThrow();

      // Only the post-edge Server change counts -- the pre-edge one is gated out by the edge-birth gate.
      assertThat(scored.matrices().get(Duration.ZERO).total()).isEqualTo(1);
      assertThat(scored.edgeBirthSha()).isEqualTo(repo.commits().get(2).getName());

      // Independent change frequency, counted over the pair's full survivor history.
      assertThat(scored.freqServer()).isEqualTo(2); // pre-edge + post-edge Server commits
      assertThat(scored.freqClient()).isEqualTo(1); // the edge-birth commit itself
    }
  }

  @Test
  void reportsSupportConfidenceAndReactionLagAcrossCoChangedCommits() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant t0 = Instant.parse("2020-01-01T00:00:00Z");
      Instant serverOnly = t0.plus(Duration.ofDays(400));
      Instant reacting = serverOnly.plus(Duration.ofDays(10));
      Instant bothChange = reacting.plus(Duration.ofDays(10));

      // Edge already exists at the very first commit -> edge-birth == t0, so every later commit
      // is edge-birth-gated in.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server = new Server();
                public void go() { server.m(); }
              }
              """)
          .commit("establish, edge already present", t0);

      // Server-only change; Client reacts 10 days later, in its own separate commit.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
                public void hidden1() {}
              }
              """)
          .commit("server-only change", serverOnly);

      repo.writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server = new Server();
                public void go() { server.m(); System.out.println("reacted"); }
              }
              """)
          .commit("client reacts, 10 days later", reacting);

      // Both files change in the SAME commit -> a support co-occurrence and a zero-lag reaction.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
                public void hidden1() {}
                public void hidden2() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server = new Server();
                public void go() { server.m(); System.out.println("reacted"); System.out.println("again"); }
              }
              """)
          .commit("both change together", bothChange);

      AnalysisReport report = scorer.analyze(repo.workingDir());
      PairScore scored = pair(report.pairScores(), "pkg.Client", "pkg.Server").orElseThrow();

      // ROSE support/confidence: only the "both change together" survivor transaction has both entities present.
      assertThat(scored.freqClient()).isEqualTo(2); // reacting + bothChange
      assertThat(scored.freqServer()).isEqualTo(2); // serverOnly + bothChange
      assertThat(scored.support()).isEqualTo(1);
      assertThat(scored.confClientToServer()).isEqualTo(0.5);
      assertThat(scored.confServerToClient()).isEqualTo(0.5);

      // Reaction lag: serverOnly's reaction lag is 10 days; bothChange's own co-change is a 0-day lag.
      assertThat(scored.reactionLag()).isNotNull();
      assertThat(scored.reactionLag().reactionCount()).isEqualTo(2);
      assertThat(scored.reactionLag().median()).isEqualTo(Duration.ZERO);
      assertThat(scored.reactionLag().q3()).isEqualTo(Duration.ofDays(10));
      assertThat(scored.reactionLag().max()).isEqualTo(Duration.ofDays(10));
    }
  }

  @Test
  void secondaryClassificationProducedForRippleFromUpstreamExposingChange() throws Exception {
    // u -> s -> c chain: u's exposing change ripples into s shortly after, so s's own commit
    // should classify as SECONDARY for pair (c, s) --
    // "ChangeOrigin never matches" entry.
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant t0 = Instant.parse("2020-01-01T00:00:00Z");
      Instant uExposingCommit = t0.plus(Duration.ofDays(400));
      Instant sCommit = uExposingCommit.plus(Duration.ofDays(1));

      repo.writeFile(
              "src/main/java/pkg/U.java",
              """
              package pkg;
              public class U {
                public void um() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/S.java",
              """
              package pkg;
              public class S {
                private U u = new U();
                public void go() { u.um(); }
                public void sm() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/C.java",
              """
              package pkg;
              public class C {
                private S s = new S();
                public void go() { s.sm(); }
              }
              """)
          .commit("establish u->s->c chain", t0);

      // U's own change is EXPOSING for pair (S, U) -- S calls u.um().
      repo.writeFile(
              "src/main/java/pkg/U.java",
              """
              package pkg;
              public class U {
                public void um() { System.out.println("u changed"); }
              }
              """)
          .commit("U changes, exposing to S", uExposingCommit);

      // S's own change, one day later -- well within the 14-day ripple window.
      repo.writeFile(
              "src/main/java/pkg/S.java",
              """
              package pkg;
              public class S {
                private U u = new U();
                public void go() { u.um(); }
                public void sm() { System.out.println("s changed"); }
              }
              """)
          .commit("S changes shortly after U's exposing change", sCommit);

      AnalysisReport report = scorer.analyze(repo.workingDir());
      PairScore scored = pair(report.pairScores(), "pkg.C", "pkg.S").orElseThrow();

      assertThat(scored.secondaryMatrix().total()).isGreaterThan(0);
    }
  }

  @Test
  void buildClientCoChanged_windowIsInclusiveOfExactBoundaryButExcludesJustOutside() {
    Instant t0 = Instant.parse("2020-01-01T00:00:00Z");
    Instant t1 = t0.plus(Duration.ofDays(100));

    CommitClassification cc0 = new CommitClassification("s0", t0, Visibility.EXPOSING, List.of());
    CommitClassification cc1 = new CommitClassification("s1", t1, Visibility.EXPOSING, List.of());

    // Exactly on the upper boundary of cc0's window -> must still count as co-changed.
    Instant atBoundary = t0.plus(RepoScorer.HEADLINE_WINDOW);
    // One second past cc1's window -> must not count.
    Instant justOutside = t1.plus(RepoScorer.HEADLINE_WINDOW).plusSeconds(1);
    Map<String, List<Instant>> commitTimesByFqn =
        Map.of("pkg.Client", List.of(atBoundary, justOutside));

    List<Boolean> result =
        RepoScorer.buildClientCoChanged(
            List.of(cc0, cc1), commitTimesByFqn, "pkg.Client", RepoScorer.HEADLINE_WINDOW);

    assertThat(result).containsExactly(true, false);
  }

  @Test
  void retainsEdgeGatedServerCommitsPerPairInChronologicalOrder() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant edgeCommit = Instant.parse("2020-01-01T00:00:00Z");
      Instant hiddenCommit = edgeCommit.plus(Duration.ofDays(400));
      Instant exposingCommit = hiddenCommit.plus(Duration.ofDays(1));

      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
              }
              """)
          .writeFile(
              "src/main/java/pkg/Client.java",
              """
              package pkg;
              public class Client {
                private Server server = new Server();
                public void go() { server.m(); }
              }
              """)
          .commit("establish structural edge", edgeCommit);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
                public void hidden() {}
              }
              """)
          .commit("add unused Server.hidden()", hiddenCommit);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() { System.out.println("changed"); }
                public void hidden() {}
              }
              """)
          .commit("change Server.m()", exposingCommit);

      AnalysisReport report = scorer.analyze(repo.workingDir());

      PairKey key = new PairKey("pkg.Client", "pkg.Server");
      List<CommitClassification> gated = report.gatedCommitsByPair().get(key);
      assertThat(gated).isNotNull();
      assertThat(gated).extracting(CommitClassification::commitTime)
          .containsExactly(hiddenCommit, exposingCommit);
      assertThat(gated).extracting(CommitClassification::visibility)
          .containsExactly(Visibility.HIDDEN, Visibility.EXPOSING);
      // The retained list is exactly what the matrices were joined over.
      PropagationMatrix headline = pair(report.pairScores(), "pkg.Client", "pkg.Server").get().headline();
      assertThat(gated).hasSize(headline.total());
    }
  }

  @Test
  void threeArgAnalysisReportRetainsNoGatedCommits() {
    AnalysisReport report =
        new AnalysisReport(
            java.nio.file.Path.of("."),
            new chc.history.FilterStackResult(List.of(), Map.of(), 0, 0),
            List.of());
    assertThat(report.gatedCommitsByPair()).isEmpty();
  }
}
