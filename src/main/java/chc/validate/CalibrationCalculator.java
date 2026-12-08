package chc.validate;

import chc.changes.AtomicChange;
import chc.changes.AtomicChangeDiffer;
import chc.history.FilterStack;
import chc.history.FilterStackResult;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import chc.propagation.PropagationMatrix;
import chc.score.AnalysisReport;
import chc.score.PairScore;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.eclipse.jgit.api.errors.GitAPIException;

/**
 * Independently re-runs history extraction + filtering + atomic-change diffing (cheap, no
 * symbol-solving) to compute rho/sigma without touching the already-committed scoring
 * pipeline; gamma is read directly off the given {@link AnalysisReport}.
 */
public final class CalibrationCalculator {

  public static final double EXPECTED_RHO = 0.02;
  public static final double EXPECTED_SIGMA = 0.33;
  public static final double EXPECTED_GAMMA = 0.02;

  public CalibrationReport calculate(Path repoPath, AnalysisReport report)
      throws IOException, GitAPIException {
    List<Transaction> transactions = new HistoryExtractor().extract(repoPath);
    Instant firstCommitTime =
        transactions.isEmpty() ? Instant.EPOCH : transactions.get(0).commitTime();
    FilterStackResult filtered = new FilterStack().apply(transactions, firstCommitTime);

    AtomicChangeDiffer differ = new AtomicChangeDiffer();
    int totalChanges = 0;
    int deleteMethodCount = 0;
    int serverChangeCommits = 0;
    int interfaceChangingCommits = 0;
    for (Transaction transaction : filtered.survivors()) {
      List<AtomicChange> changes = differ.diff(repoPath, transaction);
      if (changes.isEmpty()) {
        continue;
      }
      serverChangeCommits++;
      boolean hasInterfaceChange = false;
      for (AtomicChange change : changes) {
        totalChanges++;
        if (change instanceof AtomicChange.DeleteMethod) {
          deleteMethodCount++;
        }
        if (!isInitializerOnly(change)) {
          hasInterfaceChange = true;
        }
      }
      if (hasInterfaceChange) {
        interfaceChangingCommits++;
      }
    }

    double rho =
        serverChangeCommits == 0 ? Double.NaN : interfaceChangingCommits / (double) serverChangeCommits;
    double sigma = totalChanges == 0 ? Double.NaN : deleteMethodCount / (double) totalChanges;
    double gamma = gamma(report);

    return new CalibrationReport(
        rho,
        verdict(rho, EXPECTED_RHO),
        sigma,
        verdict(sigma, EXPECTED_SIGMA),
        gamma,
        verdict(gamma, EXPECTED_GAMMA));
  }

  private double gamma(AnalysisReport report) {
    long tp = 0;
    long fn = 0;
    long total = 0;
    for (PairScore pair : report.pairScores()) {
      PropagationMatrix matrix = pair.headline();
      if (matrix == null) {
        continue;
      }
      tp += matrix.tp();
      fn += matrix.fn();
      total += matrix.total();
    }
    return total == 0 ? Double.NaN : (tp + fn) / (double) total;
  }

  private boolean isInitializerOnly(AtomicChange change) {
    return switch (change) {
      case AtomicChange.AddInstanceInit e -> true;
      case AtomicChange.DeleteInstanceInit e -> true;
      case AtomicChange.ChangeInstanceInit e -> true;
      case AtomicChange.AddStaticInit e -> true;
      case AtomicChange.DeleteStaticInit e -> true;
      case AtomicChange.ChangeStaticInit e -> true;
      default -> false;
    };
  }

  private CalibrationReport.Verdict verdict(double value, double expected) {
    if (Double.isNaN(value)) {
      return CalibrationReport.Verdict.INSUFFICIENT_DATA;
    }
    return (value > expected * 3 || value < expected / 3)
        ? CalibrationReport.Verdict.OUTSIDE_RANGE
        : CalibrationReport.Verdict.WITHIN_RANGE;
  }
}
