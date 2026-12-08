package chc.history;

import java.time.temporal.ChronoUnit;

/** Drops commits from the project's first year (Hassan) — coupling signal is noisy while a codebase is still being laid down. */
public final class FirstYearFilter implements TransactionFilter {

  private static final int FIRST_YEAR_DAYS = 365;

  @Override
  public String name() {
    return "first-year-hassan";
  }

  @Override
  public boolean keep(Transaction transaction, FilterContext context) {
    var threshold = context.firstCommitTime().plus(FIRST_YEAR_DAYS, ChronoUnit.DAYS);
    return !transaction.commitTime().isBefore(threshold);
  }
}
