package chc.structure;

/** An ordered (client, server) class pair, identified by fully-qualified name. */
public record PairKey(String client, String server) {}
