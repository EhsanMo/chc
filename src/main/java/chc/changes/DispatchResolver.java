package chc.changes;

import chc.changes.AtomicChange.LookupChange;
import chc.changes.TypeHierarchyIndex.FileFacts;
import chc.changes.TypeHierarchyIndex.MethodFacts;
import chc.changes.TypeHierarchyIndex.TypeFacts;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Computes {@code LC}: for a concrete class {@code Y} that exists
 * on both sides, and a virtual method signature reachable in {@code Y}'s superclass chain, does
 * the class that actually supplies {@code Y}'s implementation of that signature differ between
 * the old and new revision? This can fire with zero textual diff at any call site — a class
 * added or overridden anywhere in the hierarchy can retarget dispatch (Fig. 1/Fig. 4).
 *
 * <p>Only classes reachable — as the seed itself or a transitive subclass — from {@code
 * seedFqns} (the FQNs {@link MemberDiffer} found dispatch-relevant this commit) are ever chain-
 * walked: any concrete class outside that closure cannot have a changed dispatch target, since
 * its own ancestor chain didn't change.
 *
 * <p>Both sides are {@link Side}s of {@link TypeHierarchyIndex} facts, not parsed trees. The
 * {@code extends} clause is resolved structurally in {@link Side#of} — no symbol solver — which
 * is what lets one whole-run index replace a per-commit whole-tree parse.
 *
 * <p>v1 scope: superclass chains only (no interface default-method dispatch) — a known
 * limitation, not a correctness gap for the fixtures this targets.
 */
final class DispatchResolver {

  private DispatchResolver() {}

  /**
   * One revision's type universe: every class/interface by FQN and, for each class with a
   * resolvable {@code extends}, its direct superclass FQN. A superclass that isn't in the analyzed
   * tree (JDK, third-party, or unresolvable) has no entry — the chain simply ends there, exactly
   * as it did when the symbol solver couldn't resolve it.
   */
  record Side(Map<String, TypeFacts> typesByFqn, Map<String, String> directSuperclassFqn) {

    static Side of(Collection<FileFacts> files) {
      Map<String, TypeFacts> typesByFqn = new LinkedHashMap<>();
      for (FileFacts file : files) {
        for (TypeFacts type : file.types()) {
          typesByFqn.put(type.fqn(), type);
        }
      }
      Map<String, String> directSuperclassFqn = new LinkedHashMap<>();
      for (FileFacts file : files) {
        for (TypeFacts type : file.types()) {
          if (type.extendsName() == null) {
            continue;
          }
          String superFqn = resolveExtends(type, file, typesByFqn);
          if (superFqn != null) {
            directSuperclassFqn.put(type.fqn(), superFqn);
          }
        }
      }
      return new Side(typesByFqn, directSuperclassFqn);
    }

    /**
     * Java's simple-name lookup order (JLS §6.4.1 shadowing), restricted to types we have facts
     * for: (1) a member type of the class itself or any enclosing class, (2) a single-type
     * import, (3) a top-level type of the same package (which covers the same compilation unit),
     * (4) an on-demand import. A qualified name is tried as-is first, then with its leading
     * segment resolved the same way (so {@code Outer.Inner} works with {@code Outer} imported or
     * in-package).
     */
    private static String resolveExtends(TypeFacts type, FileFacts file, Map<String, TypeFacts> known) {
      String name = type.extendsName();
      if (known.containsKey(name)) {
        return name;
      }
      int firstDot = name.indexOf('.');
      String head = firstDot < 0 ? name : name.substring(0, firstDot);
      String tail = firstDot < 0 ? "" : name.substring(firstDot);

      // (1) member types visible from this class's nesting: pkg.Outer.Inner → try
      // pkg.Outer.Inner.<head>, pkg.Outer.<head>, pkg.<head>... but only within the type's own
      // enclosing chain, never the package (that's step 2).
      String enclosing = type.fqn();
      while (true) {
        String candidate = enclosing + "." + head + tail;
        if (known.containsKey(candidate)) {
          return candidate;
        }
        int lastDot = enclosing.lastIndexOf('.');
        String parent = lastDot < 0 ? "" : enclosing.substring(0, lastDot);
        if (parent.isEmpty() || parent.equals(file.packageName())) {
          break;
        }
        enclosing = parent;
      }
      // (2) single-type import — shadows a same-package type of the same name.
      for (String imp : file.imports()) {
        if (!imp.endsWith(".*") && imp.endsWith("." + head)) {
          String candidate = imp + tail;
          if (known.containsKey(candidate)) {
            return candidate;
          }
        }
      }
      // (3) same package (includes other top-level types in the same file).
      String inPackage = file.packageName().isEmpty() ? head + tail : file.packageName() + "." + head + tail;
      if (known.containsKey(inPackage)) {
        return inPackage;
      }
      // (4) on-demand import.
      for (String imp : file.imports()) {
        if (imp.endsWith(".*")) {
          String candidate = imp.substring(0, imp.length() - 1) + head + tail;
          if (known.containsKey(candidate)) {
            return candidate;
          }
        }
      }
      return null;
    }
  }

  static List<AtomicChange> resolve(Side oldSide, Side newSide, Set<String> seedFqns) {
    if (seedFqns.isEmpty()) {
      return List.of();
    }

    Set<String> concreteInBoth = new LinkedHashSet<>();
    for (var entry : oldSide.typesByFqn().entrySet()) {
      TypeFacts other = newSide.typesByFqn().get(entry.getKey());
      if (entry.getValue().concrete() && other != null && other.concrete()) {
        concreteInBoth.add(entry.getKey());
      }
    }
    concreteInBoth.retainAll(affectedClosure(seedFqns, oldSide, newSide));

    List<AtomicChange> changes = new ArrayList<>();
    for (String fqn : concreteInBoth) {
      List<TypeFacts> oldChain = superclassChain(fqn, oldSide);
      List<TypeFacts> newChain = superclassChain(fqn, newSide);

      Set<MethodSignature> candidateSignatures = new LinkedHashSet<>();
      candidateSignatures.addAll(virtualSignatures(oldChain));
      candidateSignatures.addAll(virtualSignatures(newChain));

      for (MethodSignature signature : candidateSignatures) {
        String oldTarget = resolveTarget(oldChain, signature);
        String newTarget = resolveTarget(newChain, signature);
        if (oldTarget != null && newTarget != null && !oldTarget.equals(newTarget)) {
          changes.add(new LookupChange(fqn, oldTarget, signature));
        }
      }
    }
    return changes;
  }

  /**
   * Every FQN reachable from {@code seedFqns} by following "is a direct subclass of" edges,
   * outward, on either side of the commit — the only classes whose dispatch target could
   * possibly have changed. Over-inclusive (checking a class whose target didn't actually change
   * is wasted work, not a correctness bug) is safe; under-inclusive is not, so both sides'
   * hierarchies are unioned rather than intersected.
   */
  private static Set<String> affectedClosure(Set<String> seedFqns, Side oldSide, Side newSide) {
    Map<String, List<String>> subclassesOld = invert(oldSide.directSuperclassFqn());
    Map<String, List<String>> subclassesNew = invert(newSide.directSuperclassFqn());

    Set<String> affected = new LinkedHashSet<>(seedFqns);
    Deque<String> queue = new ArrayDeque<>(seedFqns);
    while (!queue.isEmpty()) {
      String current = queue.poll();
      for (String child : subclassesOld.getOrDefault(current, List.of())) {
        if (affected.add(child)) {
          queue.add(child);
        }
      }
      for (String child : subclassesNew.getOrDefault(current, List.of())) {
        if (affected.add(child)) {
          queue.add(child);
        }
      }
    }
    return affected;
  }

  private static Map<String, List<String>> invert(Map<String, String> directSuperclassFqn) {
    Map<String, List<String>> subclasses = new LinkedHashMap<>();
    for (var entry : directSuperclassFqn.entrySet()) {
      subclasses.computeIfAbsent(entry.getValue(), k -> new ArrayList<>()).add(entry.getKey());
    }
    return subclasses;
  }

  private static List<TypeFacts> superclassChain(String startFqn, Side side) {
    List<TypeFacts> chain = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    TypeFacts current = side.typesByFqn().get(startFqn);
    while (current != null && seen.add(current.fqn())) {
      chain.add(current);
      String superFqn = side.directSuperclassFqn().get(current.fqn());
      current = superFqn == null ? null : side.typesByFqn().get(superFqn);
    }
    return chain;
  }

  private static Set<MethodSignature> virtualSignatures(List<TypeFacts> chain) {
    Set<MethodSignature> signatures = new LinkedHashSet<>();
    for (TypeFacts type : chain) {
      for (var entry : type.methods().entrySet()) {
        if (entry.getValue().virtual()) {
          signatures.add(entry.getKey());
        }
      }
    }
    return signatures;
  }

  private static String resolveTarget(List<TypeFacts> chain, MethodSignature signature) {
    for (TypeFacts type : chain) {
      MethodFacts method = type.methods().get(signature);
      if (method != null && method.hasBody()) {
        return type.fqn();
      }
    }
    return null;
  }
}
