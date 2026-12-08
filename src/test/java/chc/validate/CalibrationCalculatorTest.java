package chc.validate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import chc.fixture.FixtureRepoBuilder;
import chc.history.FilterStackResult;
import chc.propagation.PropagationMatrix;
import chc.score.AnalysisReport;
import chc.score.PairScore;
import chc.structure.PairKey;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalibrationCalculatorTest {

  @Test
  void computesRhoAndSigmaFromReDiffedSurvivorsAndGammaFromTheAnalysisReport() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      Instant bootstrap = Instant.parse("2020-01-01T00:00:00Z");
      Instant addMethod = bootstrap.plus(Duration.ofDays(400));
      Instant deleteMethod = addMethod.plus(Duration.ofDays(1));
      Instant addStaticInit = deleteMethod.plus(Duration.ofDays(1));

      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
              }
              """)
          .commit("bootstrap", bootstrap);

      // Interface change: a new public method.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
                public void n() {}
              }
              """)
          .commit("add n()", addMethod);

      // Interface change + the one DeleteMethod.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
              }
              """)
          .commit("delete n()", deleteMethod);

      // Initializer-only change: adds a static init block, no method/field touched.
      repo.writeFile(
              "src/main/java/pkg/Server.java",
              """
              package pkg;
              public class Server {
                public void m() {}
                static {
                  System.out.println("init");
                }
              }
              """)
          .commit("add static init", addStaticInit);

      List<PairScore> pairs =
          List.of(
              new PairScore(
                  new PairKey("pkg.Client1", "pkg.Server"),
                  Map.of(Duration.ofDays(14), new PropagationMatrix(1, 0, 2, 1, 1)),
                  Duration.ofDays(14),
                  1,
                  0,
                  0,
                  1,
                  0.0,
                  null,
                  0,
                  0,
                  0,
                  0.0,
                  0.0,
                  null,
                  0.0,
                  0.0,
                  Double.NaN,
                  Double.NaN,
                  null,
                  null,
                  null,
                  null),
              new PairScore(
                  new PairKey("pkg.Client2", "pkg.Server"),
                  Map.of(Duration.ofDays(14), new PropagationMatrix(2, 2, 0, 0, 4)),
                  Duration.ofDays(14),
                  1,
                  0,
                  0,
                  1,
                  0.0,
                  null,
                  0,
                  0,
                  0,
                  0.0,
                  0.0,
                  null,
                  0.0,
                  0.0,
                  Double.NaN,
                  Double.NaN,
                  null,
                  null,
                  null,
                  null));
      AnalysisReport report =
          new AnalysisReport(
              repo.workingDir(), new FilterStackResult(List.of(), Map.of(), 0, 0), pairs);

      CalibrationReport calibration =
          new CalibrationCalculator().calculate(repo.workingDir(), report);

      assertThat(calibration.rho()).isCloseTo(2.0 / 3.0, offset(1e-9));
      assertThat(calibration.rhoVerdict()).isEqualTo(CalibrationReport.Verdict.OUTSIDE_RANGE);

      assertThat(calibration.sigma()).isCloseTo(0.25, offset(1e-9));
      assertThat(calibration.sigmaVerdict()).isEqualTo(CalibrationReport.Verdict.WITHIN_RANGE);

      assertThat(calibration.gamma()).isCloseTo(0.5, offset(1e-9));
      assertThat(calibration.gammaVerdict()).isEqualTo(CalibrationReport.Verdict.OUTSIDE_RANGE);
    }
  }

  @Test
  void reportsInsufficientDataWhenNoSurvivorCommitsProduceChanges() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("src/main/java/pkg/Server.java", "package pkg;\npublic class Server {}\n")
          .commit("only commit", Instant.parse("2024-01-01T00:00:00Z"));

      AnalysisReport report =
          new AnalysisReport(
              repo.workingDir(), new FilterStackResult(List.of(), Map.of(), 0, 0), List.of());

      CalibrationReport calibration =
          new CalibrationCalculator().calculate(repo.workingDir(), report);

      assertThat(calibration.rho()).isNaN();
      assertThat(calibration.rhoVerdict()).isEqualTo(CalibrationReport.Verdict.INSUFFICIENT_DATA);
      assertThat(calibration.gamma()).isNaN();
      assertThat(calibration.gammaVerdict()).isEqualTo(CalibrationReport.Verdict.INSUFFICIENT_DATA);
    }
  }
}
