package chc.history;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Applies the five filters from the catalogue's filter stack to a transaction list, in order, and reports how
 * many each one dropped. Four filters chain in strict pipeline order — a transaction dropped by
 * an earlier filter is excluded from later filters' evaluation, so it's never double-counted.
 * {@link LargeClassCountFilter} is the one documented exception: it measures the same underlying
 * value as {@link LargeEntityCountFilter} (entity count), so its drop set is always a subset of
 * that filter's. Chaining it after the 30-entity filter would make its count trivially near-zero
 * and useless for the report, so it's evaluated independently against the same population the
 * 30-entity filter sees (post merge-filter) — informational only, it never itself removes a
 * transaction from the survivor pipeline.
 */
public final class FilterStack {

  private final MergeCommitFilter mergeCommitFilter = new MergeCommitFilter();
  private final LargeEntityCountFilter largeEntityCountFilter = new LargeEntityCountFilter();
  private final LargeClassCountFilter largeClassCountFilter = new LargeClassCountFilter();
  private final FirstYearFilter firstYearFilter = new FirstYearFilter();
  private final GeneratedMessageFilter generatedMessageFilter = new GeneratedMessageFilter();

  public FilterStackResult apply(List<Transaction> transactions, Instant firstCommitTime) {
    FilterContext context = new FilterContext(firstCommitTime);
    Map<String, Integer> dropCounts = new LinkedHashMap<>();

    List<Transaction> current = applyOperative(mergeCommitFilter, transactions, context, dropCounts);

    List<Transaction> postMerge = current;
    current = applyOperative(largeEntityCountFilter, current, context, dropCounts);

    long informationalDrops =
        postMerge.stream().filter(t -> !largeClassCountFilter.keep(t, context)).count();
    dropCounts.put(largeClassCountFilter.name(), (int) informationalDrops);

    current = applyOperative(firstYearFilter, current, context, dropCounts);
    current = applyOperative(generatedMessageFilter, current, context, dropCounts);

    long innerClassEntitiesExcluded =
        transactions.stream().mapToLong(Transaction::nestedTypeCount).sum();

    return new FilterStackResult(current, dropCounts, transactions.size(), innerClassEntitiesExcluded);
  }

  private static List<Transaction> applyOperative(
      TransactionFilter filter,
      List<Transaction> input,
      FilterContext context,
      Map<String, Integer> dropCounts) {
    List<Transaction> survivors = input.stream().filter(t -> filter.keep(t, context)).toList();
    dropCounts.put(filter.name(), input.size() - survivors.size());
    return survivors;
  }
}
