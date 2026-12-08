package chc.history;

/** Drops merge commits — their diff is never meaningfully attributable to one change. */
public final class MergeCommitFilter implements TransactionFilter {

  @Override
  public String name() {
    return "merge-commit";
  }

  @Override
  public boolean keep(Transaction transaction, FilterContext context) {
    return transaction.parentCount() <= 1;
  }
}
