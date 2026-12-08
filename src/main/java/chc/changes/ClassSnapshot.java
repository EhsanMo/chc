package chc.changes;

import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The member inventory of one type (top-level or named nested — see {@link
 * ClassSnapshotExtractor}) at one revision, keyed for {@link MemberDiffer} to diff
 * against the same type's snapshot at the other revision.
 */
public record ClassSnapshot(
    String typeFqn,
    Map<MethodSignature, CallableDeclaration<?>> members,
    Map<String, FieldSnapshot> fields,
    List<InitializerDeclaration> instanceInitializers,
    List<InitializerDeclaration> staticInitializers,
    List<String> extendsAndImplements,
    boolean isInterface,
    List<String> enumConstants) {

  /**
   * The inventory {@link MemberDiffer} diffs. {@code isInterface} and {@code enumConstants} are
   * carried for {@code chc.explain} only (an interface member without a modifier is public; an
   * enum constant is a public name a client can reference). {@link MemberDiffer} reads neither, so
   * no atomic change and no scorecard row depends on them.
   */
  public ClassSnapshot(
      String typeFqn,
      Map<MethodSignature, CallableDeclaration<?>> members,
      Map<String, FieldSnapshot> fields,
      List<InitializerDeclaration> instanceInitializers,
      List<InitializerDeclaration> staticInitializers,
      List<String> extendsAndImplements) {
    this(
        typeFqn,
        members,
        fields,
        instanceInitializers,
        staticInitializers,
        extendsAndImplements,
        false,
        List.of());
  }

  public ClassSnapshot {
    // Insertion-ordered, not Map.copyOf: Map.copyOf iterates in a per-JVM randomized order, which
    // made every array built from a snapshot (atomic changes, chc explain's rows) come out in a
    // different order on each run.
    members = Collections.unmodifiableMap(new LinkedHashMap<>(members));
    fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    instanceInitializers = List.copyOf(instanceInitializers);
    staticInitializers = List.copyOf(staticInitializers);
    extendsAndImplements = List.copyOf(extendsAndImplements);
    enumConstants = List.copyOf(enumConstants);
  }

  /**
   * One field's identity and initializer, canonicalized for {@code CFI}/{@code CSFI}
   * comparison. {@code isPublic}/{@code isProtected} exist for the interface-stability
   * classifier, which needs to tell an exposed field from a private implementation detail.
   *
   * <p>{@code isPrivate} and {@code declaredType} exist for {@code chc.explain}: the fixed
   * definition of a name change turns on whether a member was <em>private</em> (a private member
   * can never have been reached, so its removal is not a propagation event) and on whether it was
   * <em>re-typed</em>. Neither is derivable from {@code isPublic}/{@code isProtected} alone.
   * {@link MemberDiffer} compares neither, so no atomic change and no scorecard row depends on
   * them.
   */
  public record FieldSnapshot(
      String name,
      boolean isStatic,
      String initializerCanonical,
      boolean isPublic,
      boolean isProtected,
      boolean isPrivate,
      String declaredType) {

    /** Compatibility constructor for callers built before {@code chc.explain} needed the extras. */
    public FieldSnapshot(
        String name,
        boolean isStatic,
        String initializerCanonical,
        boolean isPublic,
        boolean isProtected) {
      this(name, isStatic, initializerCanonical, isPublic, isProtected, false, null);
    }
  }
}
