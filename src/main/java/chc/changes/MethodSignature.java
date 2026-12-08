package chc.changes;

import java.util.List;

/**
 * Identity for a method or constructor member: name plus erased parameter types. Two
 * overloads (e.g. {@code foo(X)} and {@code foo(Y)}) are distinct members even when one
 * parameter type is a subtype of the other (Chianti §3.1's overloading discussion).
 */
public record MethodSignature(String name, List<String> erasedParamTypes) {

  public MethodSignature {
    erasedParamTypes = List.copyOf(erasedParamTypes);
  }
}
