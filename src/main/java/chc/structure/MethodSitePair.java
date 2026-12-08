package chc.structure;

/**
 * {@code MM} breadth key: one distinct (caller callable, resolved callee) pair. {@code
 * callerSignature} is {@code "<no-enclosing-callable>"} for call sites with no enclosing
 * method/constructor (field initializers, static/instance initializer blocks).
 */
public record MethodSitePair(String callerSignature, String calleeQualifiedSignature) {}
