package chc.history;

/**
 * Drops commits touching more than 100 entities (D'Ambros). Same underlying measure as {@link
 * LargeEntityCountFilter} — its drop set is always a subset of that filter's — so {@link
 * FilterStack} evaluates it independently, purely for the report, rather than chaining it after
 * the 30-entity filter (which would make its count trivially redundant).
 */
public final class LargeClassCountFilter implements TransactionFilter {

  private static final int MAX_ENTITIES = 100;

  @Override
  public String name() {
    return "large-class-count-100-dambros";
  }

  @Override
  public boolean keep(Transaction transaction, FilterContext context) {
    return transaction.entities().size() <= MAX_ENTITIES;
  }
}
