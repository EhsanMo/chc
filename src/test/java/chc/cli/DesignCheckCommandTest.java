package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import picocli.CommandLine;

class DesignCheckCommandTest {

  private final StringWriter out = new StringWriter();
  private final StringWriter err = new StringWriter();
  private final CommandLine cli = new CommandLine(new Chc())
      .setOut(new PrintWriter(out, true))
      .setErr(new PrintWriter(err, true));

  @Test
  void adapterLowersCouplingForThreeClientsWithStableTargets() {
    int code = cli.execute("design-check", "--regime", "interposition",
        "--k", "3", "--sigma", ".05", "--beta", ".6");

    assertThat(code).isZero();
    assertThat(out.toString().lines()).containsExactly(
        "Regime: interposition",
        "C(B) lower bound: 1.8000",
        "C(P) upper bound: 0.8000",
        "VERDICT: LOWERS, margin = 1.0000");
    assertThat(err.toString()).isEmpty();
  }

  @Test
  void interpositionWithOneClientIsNotGuaranteed() {
    int code = cli.execute("design-check", "--regime", "interposition",
        "--k", "1", "--sigma", ".05", "--beta", ".6");

    assertThat(code).isEqualTo(2);
    assertThat(out.toString()).contains("VERDICT: NOT GUARANTEED");
  }

  @Test
  void interpositionRequiresAStrictDecreaseAtTheAdapterThreshold() {
    int code = cli.execute("design-check", "--regime", "interposition",
        "--k", "3", "--sigma", ".5", "--beta", "1");

    assertThat(code).isEqualTo(2);
    assertThat(out.toString()).contains("VERDICT: NOT GUARANTEED, margin = 0.0");
  }

  @ParameterizedTest
  @CsvSource({"0, 0, LOWERS", "1, 2, NOT GUARANTEED"})
  void adapterLowersCouplingAtTheProxyThreshold(String r, int exitCode, String verdict) {
    int code = cli.execute("design-check", "--regime", "interposition",
        "--k", "3", "--sigma", ".25", "--beta", ".625", "--r", r);

    assertThat(code).isEqualTo(exitCode);
    assertThat(out.toString()).contains("VERDICT: " + verdict);
  }

  @Test
  void inversionUsesTheSumOfExplicitLowerBounds() {
    int code = cli.execute("design-check", "--regime", "inversion",
        "--m", "3", "--sigma", ".05", "--beta", ".1", "--betas", ".2,.4");

    assertThat(code).isZero();
    assertThat(out.toString()).contains("C(B) lower bound: 0.6", "C(P) upper bound: 0.15", "VERDICT: LOWERS");
  }

  @ParameterizedTest
  @CsvSource({".25, 2, 2, NOT GUARANTEED", ".5, 2, 2, NOT GUARANTEED",
      ".125, 2, 0, LOWERS", ".125, 1, 2, NOT GUARANTEED"})
  void inversionUsesBetaForEachRemovedEdgeWhenTheListIsOmitted(
      String sigma, String removed, int exitCode, String verdict) {
    int code = cli.execute("design-check", "--regime", "inversion",
        "--m", "2", "--sigma", sigma, "--beta", ".25", "--removed", removed);

    assertThat(code).isEqualTo(exitCode);
    assertThat(out.toString()).contains("VERDICT: " + verdict);
  }

  @Test
  void inversionDefaultsToOneRemovedEdge() {
    int code = cli.execute("design-check", "--regime", "inversion",
        "--m", "2", "--sigma", ".125", "--beta", ".25");

    assertThat(code).isEqualTo(2);
    assertThat(out.toString()).contains("VERDICT: NOT GUARANTEED, margin = 0.0");
  }

  @Test
  void withoutBoundsExplainsTheEqualWeightClaim() {
    int code = cli.execute("design-check", "--regime", "interposition");

    assertThat(code).isZero();
    assertThat(out.toString().lines()).singleElement().asString()
        .contains("only the equal-weight claim holds", "positive weight",
            "impact coupling = weight * out-degree", "ranks classes as directed out-degree");
    assertThat(err.toString()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
      "'--regime interposition --sigma .05', --sigma and --beta",
      "'--regime inversion --beta .6', --sigma and --beta",
      "'--regime interposition --sigma 1.1 --beta .6 --k 3', --sigma",
      "'--regime interposition --sigma NaN --beta .6 --k 3', --sigma",
      "'--regime interposition --sigma .05 --beta -1 --k 3', --beta",
      "'--regime interposition --sigma .05 --beta .6', --k",
      "'--regime interposition --sigma .05 --beta .6 --k 0', --k",
      "'--regime interposition --sigma .05 --beta .6 --k 3 --r 2', --r",
      "'--regime inversion --sigma .05 --beta .6', --m",
      "'--regime inversion --sigma .05 --beta .6 --m -1', --m",
      "'--regime inversion --sigma .05 --beta .6 --m 3 --removed -1', --removed",
      "'--regime inversion --sigma .05 --beta .6 --m 3 --betas .5,0', --betas",
      "'--regime inversion --sigma .05 --beta .6 --m 3 --betas .5,abc', --betas",
      "'--regime unknown', --regime",
      "'--sigma .05', --regime"
  })
  void invalidInputExplainsTheReasonOnStderr(String args, String reason) {
    int code = cli.execute(("design-check " + args).split(" "));

    assertThat(code).isEqualTo(1);
    assertThat(out.toString()).isEmpty();
    assertThat(err.toString()).contains(reason);
  }
}
