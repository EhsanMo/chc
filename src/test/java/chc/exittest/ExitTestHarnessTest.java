package chc.exittest;

import static org.assertj.core.api.Assertions.assertThat;

import chc.exittest.ExitTestHarness.BaselineResult;
import chc.exittest.ExitTestHarness.ExitTestReport;
import chc.fixture.FixtureRepoBuilder;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;

class ExitTestHarnessTest {

  @Test
  void runsEndToEndAndProducesInternallyConsistentPrecisionAt20() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      Instant c1 = bootstrap.plus(Duration.ofDays(400));
      Instant c2 = c1.plus(Duration.ofDays(10));
      Instant c3 = c2.plus(Duration.ofDays(10));
      Instant c4 = c3.plus(Duration.ofDays(10));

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
          .commit("c1: train co-change", c1);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void shutdown() { }
                public void reset() {}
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
                public void restart() { server.reset(); }
              }
              """)
          .commit("c2: calibration-test co-change", c2);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void shutdown() { }
                public void reset() {}
                public void ping() {}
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
                public void restart() { server.reset(); }
                public void check() { server.ping(); }
              }
              """)
          .commit("c3: t2 boundary", c3);
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void process() {}
                public void shutdown() { }
                public void reset() {}
                public void ping() {}
                public void drain() {}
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
                public void restart() { server.reset(); }
                public void check() { server.ping(); }
                public void drain() { server.drain(); }
              }
              """)
          // ClientB->Server exists only from c4 onward — strictly after t2 (c3). If the harness
          // measured structure at HEAD instead of at the t2 snapshot, this pair would show up
          // in every baseline's candidate population; it must not.
          .writeFile(
              "src/main/java/pkg/ClientB.java",
              """
              package pkg;
              public class ClientB {
                private Server server;
                public void ping() { server.drain(); }
              }
              """)
          .commit("c4: eval-window co-change + a post-t2-only structural pair", c4);

      RevCommit c3Commit = repo.commits().get(3);

      ExitTestReport report = new ExitTestHarness().run(repo.workingDir(), 0.4, 0.7);

      // 5 transactions: floor(0.4*5)=2 -> t1 boundary at c2; floor(0.7*5)=3 -> t2 boundary at c3.
      assertThat(report.t2Sha()).isEqualTo(c3Commit.getName());
      assertThat(report.calibration().trainTransactions()).isEqualTo(2);
      assertThat(report.calibration().testTransactions()).isEqualTo(1);
      assertThat(report.evalTransactions()).isEqualTo(2);
      assertThat(report.calibrationCard().candidates()).hasSize(3);
      // n=1 in the calibration-test window is too little evidence for any candidate to be
      // PREDICTIVE — the card correctly refuses rather than fabricating a verdict.
      assertThat(report.calibrationCard().status()).isEqualTo(chc.rank.RankStatus.REFUSED);
      assertThat(report.calibrationCard().candidates())
          .allSatisfy(c -> assertThat(c.used()).isFalse());

      for (BaselineResult r :
          List.of(
              report.cbo(), report.sloc(), report.pastCoChangeSupport(), report.coccAlone(),
              report.p0Pooled(), report.p0WithinClient())) {
        assertThat(r.selected()).isGreaterThanOrEqualTo(0);
        assertThat(r.hits()).isBetween(0, r.selected());
        if (r.precisionAt20() != null) {
          assertThat(r.precisionAt20()).isBetween(0.0, 1.0);
        }
      }
      // Structure is measured at the t2 snapshot (c3), not at HEAD (c4): ClientB->Server exists
      // only from c4 onward, so it must be absent from every candidate population — exactly one
      // pair (Client -> Server) is selected, not two. That one pair has a genuine eval-window
      // co-change (c4), so every baseline that ranks purely on structural/co-change value (not
      // gated by the — here REFUSED — calibration card) scores a hit on it.
      for (BaselineResult r : List.of(report.cbo(), report.sloc(), report.coccAlone())) {
        assertThat(r.selected()).as(r.name() + " selected").isEqualTo(1);
        assertThat(r.hits()).as(r.name() + " hits").isEqualTo(1);
      }
      // The card is REFUSED, so the calibrated ranking correctly selects nothing rather than fabricate
      // an order — this is the refuse-to-rank behavior, not a harness bug.
      assertThat(report.p0Pooled().selected()).isZero();
      assertThat(report.p0WithinClient().selected()).isZero();
      // Client -> Server co-changed before t2, so the cold-start population is empty.
      assertThat(report.coldStart().pairs()).isZero();
      assertThat(report.coldStart().baseRate()).isNull();
      assertThat(report.coldStart().rankings())
          .allSatisfy(c -> assertThat(c.atK().selected()).isZero());
    }
  }
}
