package chc.history;

/** Drops commits touching more than 30 entities (ROSE) — too broad to carry a coupling signal. */
public final class LargeEntityCountFilter implements TransactionFilter {

  private static final int MAX_ENTITIES = 30;

  @Override
  public String name() {
    return "large-entity-count-30-rose";
  }

  @Override
  public boolean keep(Transaction transaction, FilterContext context) {
    return transaction.entities().size() <= MAX_ENTITIES;
  }
}
