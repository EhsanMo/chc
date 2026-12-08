package chc.history;

import java.util.List;
import java.util.Map;

/**
 * Outcome of running {@link FilterStack#apply}. {@code innerClassEntitiesExcluded} is summed
 * across every input transaction regardless of filtering — it's an entity-level exclusion count
 * ({@link EntityExtractor}'s nested-type count), not a dropped-transaction count.
 */
public record FilterStackResult(
    List<Transaction> survivors,
    Map<String, Integer> dropCounts,
    int inputCount,
    long innerClassEntitiesExcluded) {}
