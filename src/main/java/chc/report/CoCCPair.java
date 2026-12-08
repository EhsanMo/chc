package chc.report;

/**
 * One ordered (client, server) pair's conceptual coupling value for the audit report.
 *
 * @param client client class FQN
 * @param server server class FQN
 * @param cocc CoCC(c,s) cosine similarity in [0.0, 1.0]
 */
public record CoCCPair(String client, String server, double cocc) {}
