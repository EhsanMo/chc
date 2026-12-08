package chc.history;

import java.time.Instant;

/** Cross-transaction state a {@link TransactionFilter} needs but can't derive from one {@link Transaction} alone. */
public record FilterContext(Instant firstCommitTime) {}
