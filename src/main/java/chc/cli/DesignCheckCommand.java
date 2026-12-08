package chc.cli;

import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

@Command(
    name = "design-check",
    mixinStandardHelpOptions = true,
    exitCodeOnInvalidInput = 1,
    description = "Check whether a pattern lowers impact coupling without history. "
        + "A LOWERS verdict guarantees a decrease for every volatility within the bounds because "
        + "impact coupling increases monotonically with each target's volatility.")
public final class DesignCheckCommand implements Callable<Integer> {

  enum Regime {
    interposition, inversion
  }

  @Spec
  private CommandSpec spec;

  @Option(names = "--regime", required = true, description = "${COMPLETION-CANDIDATES}")
  private Regime regime;

  @Option(names = "--sigma", description = "Upper bound on stable target volatility in (0, 1].")
  private Double sigma;

  @Option(names = "--beta", description = "Lower bound on volatile target volatility in (0, 1].")
  private Double beta;

  @Option(names = "--k", description = "Number of clients sharing the volatile server (interposition).")
  private Integer k;

  @Option(names = "--r", defaultValue = "0", description = "0 for Adapter or 1 for Proxy (interposition).")
  private int r;

  @Option(names = "--m", description = "Number of stable edges left (inversion).")
  private Integer m;

  @Option(
      names = "--betas",
      split = ",",
      description = "Comma-separated lower bounds of removed volatile edges (inversion).")
  private List<Double> betas;

  @Option(
      names = "--removed",
      defaultValue = "1",
      description = "Number of removed volatile edges when --betas is omitted (inversion).")
  private int removed;

  @Override
  public Integer call() {
    if (sigma != null && !isVolatility(sigma)) {
      return invalid("--sigma must be in (0, 1].");
    }
    if (beta != null && !isVolatility(beta)) {
      return invalid("--beta must be in (0, 1].");
    }
    if (k != null && k < 1) {
      return invalid("--k must be at least 1.");
    }
    if (r != 0 && r != 1) {
      return invalid("--r must be 0 (Adapter) or 1 (Proxy).");
    }
    if (m != null && m < 0) {
      return invalid("--m must be nonnegative.");
    }
    if (removed < 0) {
      return invalid("--removed must be nonnegative.");
    }
    if (betas != null && (betas.isEmpty() || !betas.stream().allMatch(DesignCheckCommand::isVolatility))) {
      return invalid("--betas must contain lower bounds in (0, 1].");
    }

    PrintWriter out = spec.commandLine().getOut();
    if (sigma == null && beta == null && betas == null) {
      out.println("Without bounds, only the equal-weight claim holds: when every server has the same "
          + "positive weight, impact coupling = weight * out-degree and ranks classes as directed out-degree does.");
      return 0;
    }
    boolean needsBeta = regime == Regime.interposition || betas == null;
    if (sigma == null || (needsBeta && beta == null)) {
      return invalid("--sigma and --beta are both required for a verdict (--betas replaces --beta for inversion).");
    }
    if (regime == Regime.interposition && k == null) {
      return invalid("--k is required for interposition.");
    }
    if (regime == Regime.inversion && m == null) {
      return invalid("--m is required for inversion.");
    }

    Bounds bounds;
    if (regime == Regime.interposition) {
      bounds = calculateBounds(regime, sigma, beta, k, r);
    } else {
      double volatileLowerSum = betas == null
          ? removed * beta
          : betas.stream().mapToDouble(Double::doubleValue).sum();
      bounds = calculateBounds(regime, sigma, volatileLowerSum, m, r);
    }
    boolean lowers = bounds.pattern() < bounds.baseline();
    out.println("Regime: " + regime);
    out.println("C(B) lower bound: " + String.format("%.4f", bounds.baseline()));
    out.println("C(P) upper bound: " + String.format("%.4f", bounds.pattern()));
    out.println("VERDICT: " + (lowers ? "LOWERS" : "NOT GUARANTEED")
        + ", margin = " + String.format("%.4f", bounds.baseline() - bounds.pattern()));
    return lowers ? 0 : 2;
  }

  static Bounds calculateBounds(Regime regime, double sigma, double volatileLower, int count, int r) {
    return switch (regime) {
      case interposition -> new Bounds(count * volatileLower, (count + 1.0 + r) * sigma + volatileLower);
      case inversion -> new Bounds(volatileLower, count * sigma);
    };
  }

  record Bounds(double baseline, double pattern) {}

  private static boolean isVolatility(double value) {
    return value > 0.0 && value <= 1.0;
  }

  private int invalid(String reason) {
    spec.commandLine().getErr().println(reason);
    return 1;
  }
}
