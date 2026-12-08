package chc.classmetrics;

/**
 * {@code PDS(c,s) = 1/(1+IF(c,s))}: the pairwise half of Yau &amp; Collofello's design
 * stability, using this tool's existing instability factor as the per-pair ripple
 * fraction (depth-1, non-transitive, matching the metric's own description). {@link
 * ClassMetrics#dlre()}/{@link ClassMetrics#ds()} are the per-server aggregate of this same
 * quantity, summed over {@code s}'s direct clients.
 */
public record PairwiseDesignStability(String client, String server, double pds) {}
