package chc.history;

/** One noise-reduction rule from the filter stack. */
public interface TransactionFilter {

  String name();

  boolean keep(Transaction transaction, FilterContext context);
}
