package chc.explain;

import chc.changes.AtomicChange;
import chc.changes.ClassSnapshot;
import chc.changes.MethodSignature;
import chc.explain.ExplainRow.ServerChange;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tags each atomic change on the server as a name change, member birth, or a body edit, against the
 * definition, repeated verbatim here:
 *
 * <blockquote>
 * A name change removes, renames, re-types, or <b>narrows</b> the visibility of a member of the
 * server, or of the server type itself. Body edits, visibility <b>widening</b>, and modifier changes
 * that keep the client legal ({@code final}/{@code synchronized}/{@code static}) are not name
 * changes; additions are member births, not name changes.
 * </blockquote>
 *
 * <p>Renames and re-types have no Chianti category of their own: both decompose into a
 * {@code DeleteMethod} of the old signature plus an {@code AddMethod} of the new one (Chianti keys a
 * method by name plus erased parameter types). The delete half is the name change; the add half is
 * member birth. That is the right reading for this classification: the client breaks on the
 * disappearance, not on the appearance.
 *
 * <p><b>Known instrument gaps, counted rather than fixed</b> (fixing the classifier comes later,
 * judged against the hand labels, never the reverse):
 *
 * <ul>
 *   <li>{@code MemberDiffer} emits {@code ChangeMethod(interfaceAffecting = true)} for <em>any</em>
 *       modifier delta, so a widening and a {@code final} both arrive tagged the same way as a
 *       narrowing. This class re-reads the two revisions' modifiers and separates them; the
 *       classifier's own verdict is carried alongside, unchanged, for later scoring.
 *   <li>A member whose <em>only</em> edit is a visibility change produces no atomic change at all
 *       for a field, and an {@code interfaceAffecting} {@code ChangeMethod} for a method. Both
 *       revisions' snapshots are compared directly so a snapshot-only narrowing is still reported,
 *       flagged {@code snapshotOnly}.
 *   <li>Type-level visibility is not recorded by {@link ClassSnapshot} at all, so a narrowing of the
 *       server <em>type</em> itself is missed; only its removal is seen.
 *   <li>Generic arguments are erased by {@code ClassSnapshotExtractor}, so a re-type from
 *       {@code List&lt;String&gt;} to {@code List&lt;Integer&gt;} on a parameter is invisible.
 *       Return-type and field-type re-types are detected; parameter re-types arrive as DM + AM.
 * </ul>
 */
final class NameChangeTagger {

  /** Modifier changes that leave every existing client legal — never a name change on their own. */
  private static final Set<Modifier.Keyword> LEGALITY_PRESERVING =
      Set.of(Modifier.Keyword.FINAL, Modifier.Keyword.SYNCHRONIZED, Modifier.Keyword.STATIC);

  /** Java visibility, ordered so that a smaller ordinal is strictly narrower. */
  enum Visibility {
    PRIVATE,
    PACKAGE,
    PROTECTED,
    PUBLIC
  }

  private final ClassSnapshot before;
  private final ClassSnapshot after;

  NameChangeTagger(ClassSnapshot before, ClassSnapshot after) {
    this.before = before;
    this.after = after;
  }

  /**
   * The tagged change set for one server commit: every atomic change the classifier attributed to
   * this server, plus any visibility narrowing only the snapshots reveal.
   */
  List<ServerChange> tag(List<AtomicChange> serverChanges) {
    List<ServerChange> tagged = new ArrayList<>();
    Set<String> alreadyNamed = new LinkedHashSet<>();
    for (AtomicChange change : serverChanges) {
      ServerChange row = tagOne(change);
      tagged.add(row);
      if (row.kind() == ServerChange.Kind.NAME_CHANGE) {
        alreadyNamed.add(row.member());
      }
    }
    // Suppress only a narrowing an atomic change already reported AS a name change. Keying on any
    // change of any kind would lose a field that narrowed and was re-initialised in one commit:
    // MemberDiffer emits CFI for that, which is a body row, and the narrowing would vanish behind
    // it.
    for (ServerChange row : snapshotOnlyChanges()) {
      if (!alreadyNamed.contains(row.member())) {
        tagged.add(row);
      }
    }
    return tagged;
  }

  private ServerChange tagOne(AtomicChange change) {
    return switch (change) {
      case AtomicChange.DeleteClass c ->
          nameChange("DC", simpleName(c.typeFqn()), "the type was removed", null, null);
      case AtomicChange.DeleteMethod c ->
          nameChange(
              "DM",
              display(c.signature()),
              "the member was removed, renamed, or re-typed",
              name(methodVisibility(before, c.signature())),
              null);
      case AtomicChange.DeleteField c ->
          nameChange(
              "DF",
              c.fieldName(),
              "the field was removed or renamed",
              name(fieldVisibility(before, c.fieldName())),
              null);
      case AtomicChange.AddClass c -> memberBirth("AC", simpleName(c.typeFqn()));
      case AtomicChange.AddMethod c -> memberBirth("AM", display(c.signature()));
      case AtomicChange.AddField c -> memberBirth("AF", c.fieldName());
      case AtomicChange.ChangeMethod c -> changeMethod(c);
      case AtomicChange.LookupChange c ->
          body(
              "LC",
              display(c.signature()),
              "dispatch changed; the name the client compiles against did not");
      case AtomicChange.ChangeFieldInit c ->
          body("CFI", c.fieldName(), "an initializer expression changed");
      case AtomicChange.ChangeStaticFieldInit c ->
          body("CSFI", c.fieldName(), "an initializer expression changed");
      case AtomicChange.AddInstanceInit c -> body("AI", "<init block " + c.index() + ">", "initializer block");
      case AtomicChange.DeleteInstanceInit c -> body("DI", "<init block " + c.index() + ">", "initializer block");
      case AtomicChange.ChangeInstanceInit c -> body("CI", "<init block " + c.index() + ">", "initializer block");
      case AtomicChange.AddStaticInit c -> body("ASI", "<static block " + c.index() + ">", "initializer block");
      case AtomicChange.DeleteStaticInit c -> body("DSI", "<static block " + c.index() + ">", "initializer block");
      case AtomicChange.ChangeStaticInit c -> body("CSI", "<static block " + c.index() + ">", "initializer block");
    };
  }

  private ServerChange changeMethod(AtomicChange.ChangeMethod change) {
    Visibility from = methodVisibility(before, change.signature());
    Visibility to = methodVisibility(after, change.signature());
    String member = display(change.signature());
    if (from != null && to != null && to.ordinal() < from.ordinal()) {
      return nameChange(
          "CM", member, "visibility narrowed " + name(from) + " to " + name(to), name(from), name(to));
    }
    // A re-typed return is a name change by the definition used here and breaks every client that
    // assigns the result. MethodSignature is name plus erased parameter types, so a parameter
    // re-type already arrives as DM + AM; only the return type needs looking up here.
    String oldReturn = returnType(before, change.signature());
    String newReturn = returnType(after, change.signature());
    if (oldReturn != null && newReturn != null && !oldReturn.equals(newReturn)) {
      return nameChange(
          "CM", member, "return type re-typed " + oldReturn + " to " + newReturn, name(from), name(to));
    }
    if (!change.interfaceAffecting()) {
      return body("CM", member, "body edit");
    }
    if (from != null && to != null && to.ordinal() > from.ordinal()) {
      return new ServerChange(
          "CM",
          member,
          ServerChange.Kind.BODY,
          "visibility widened " + name(from) + " to " + name(to) + "; every existing client stays legal",
          name(from),
          name(to),
          false);
    }
    Set<Modifier.Keyword> delta = modifierDelta(change.signature());
    boolean legalityPreserving = !delta.isEmpty() && LEGALITY_PRESERVING.containsAll(delta);
    return new ServerChange(
        "CM",
        member,
        ServerChange.Kind.BODY,
        legalityPreserving
            ? "modifier change (" + render(delta) + ") that keeps the client legal"
            : "modifier change with no visibility narrowing",
        name(from),
        name(to),
        false);
  }

  /**
   * Visibility narrowings visible only by comparing the two snapshots — the case
   * {@code MemberDiffer} emits nothing for.
   */
  private String returnType(ClassSnapshot snapshot, MethodSignature signature) {
    if (snapshot == null) {
      return null;
    }
    CallableDeclaration<?> member = snapshot.members().get(signature);
    return member instanceof MethodDeclaration method ? method.getType().toString() : null;
  }

  private List<ServerChange> snapshotOnlyChanges() {
    List<ServerChange> found = new ArrayList<>();
    if (before == null || after == null) {
      return found;
    }
    for (MethodSignature signature : before.members().keySet()) {
      Visibility from = methodVisibility(before, signature);
      Visibility to = methodVisibility(after, signature);
      if (from != null && to != null && to.ordinal() < from.ordinal()) {
        found.add(
            new ServerChange(
                "CM",
                display(signature),
                ServerChange.Kind.NAME_CHANGE,
                "visibility narrowed " + name(from) + " to " + name(to),
                name(from),
                name(to),
                true));
      }
    }
    // Enum constants are public names no atomic change covers (MemberDiffer does not see them), so
    // a removed or renamed constant is found here or not at all.
    for (String constant : before.enumConstants()) {
      if (!after.enumConstants().contains(constant)) {
        found.add(
            new ServerChange(
                "DF",
                constant,
                ServerChange.Kind.NAME_CHANGE,
                "the enum constant was removed or renamed",
                "public",
                null,
                true));
      }
    }
    for (Map.Entry<String, ClassSnapshot.FieldSnapshot> entry : before.fields().entrySet()) {
      Visibility from = fieldVisibility(before, entry.getKey());
      Visibility to = fieldVisibility(after, entry.getKey());
      if (from != null && to != null && to.ordinal() < from.ordinal()) {
        found.add(
            new ServerChange(
                "CF",
                entry.getKey(),
                ServerChange.Kind.NAME_CHANGE,
                "visibility narrowed " + name(from) + " to " + name(to),
                name(from),
                name(to),
                true));
        continue;
      }
      // A re-typed field emits no atomic change at all — MemberDiffer compares only static-ness
      // and the initializer — so this is the only place it can be seen.
      String oldType = entry.getValue().declaredType();
      ClassSnapshot.FieldSnapshot newField = after.fields().get(entry.getKey());
      String newType = newField == null ? null : newField.declaredType();
      if (oldType != null && newType != null && !oldType.equals(newType)) {
        found.add(
            new ServerChange(
                "CF",
                entry.getKey(),
                ServerChange.Kind.NAME_CHANGE,
                "field re-typed " + oldType + " to " + newType,
                name(from),
                name(to),
                true));
      }
    }
    return found;
  }

  private Set<Modifier.Keyword> modifierDelta(MethodSignature signature) {
    Set<Modifier.Keyword> oldModifiers = methodModifiers(before, signature);
    Set<Modifier.Keyword> newModifiers = methodModifiers(after, signature);
    Set<Modifier.Keyword> delta = new LinkedHashSet<>(oldModifiers);
    delta.addAll(newModifiers);
    delta.removeIf(m -> oldModifiers.contains(m) && newModifiers.contains(m));
    return delta;
  }

  private Set<Modifier.Keyword> methodModifiers(ClassSnapshot snapshot, MethodSignature signature) {
    if (snapshot == null) {
      return Set.of();
    }
    CallableDeclaration<?> member = snapshot.members().get(signature);
    if (member == null) {
      return Set.of();
    }
    Set<Modifier.Keyword> keywords = new LinkedHashSet<>();
    member.getModifiers().forEach(m -> keywords.add(m.getKeyword()));
    return keywords;
  }

  private Visibility methodVisibility(ClassSnapshot snapshot, MethodSignature signature) {
    if (snapshot == null || !snapshot.members().containsKey(signature)) {
      return null;
    }
    Set<Modifier.Keyword> keywords = methodModifiers(snapshot, signature);
    if (keywords.contains(Modifier.Keyword.PUBLIC)) {
      return Visibility.PUBLIC;
    }
    if (keywords.contains(Modifier.Keyword.PROTECTED)) {
      return Visibility.PROTECTED;
    }
    if (keywords.contains(Modifier.Keyword.PRIVATE)) {
      return Visibility.PRIVATE;
    }
    // An interface member with no modifier is public, not package-private. Without this, dropping
    // a redundant "public" from an interface method read as a narrowing.
    return snapshot.isInterface() ? Visibility.PUBLIC : Visibility.PACKAGE;
  }

  private Visibility fieldVisibility(ClassSnapshot snapshot, String fieldName) {
    if (snapshot == null) {
      return null;
    }
    ClassSnapshot.FieldSnapshot field = snapshot.fields().get(fieldName);
    if (field == null) {
      return null;
    }
    // Interface fields are implicitly public static final.
    if (field.isPublic() || (snapshot.isInterface() && !field.isPrivate())) {
      return Visibility.PUBLIC;
    }
    if (field.isProtected()) {
      return Visibility.PROTECTED;
    }
    return field.isPrivate() ? Visibility.PRIVATE : Visibility.PACKAGE;
  }

  private ServerChange nameChange(
      String category, String member, String reason, String visBefore, String visAfter) {
    return new ServerChange(
        category, member, ServerChange.Kind.NAME_CHANGE, reason, visBefore, visAfter, false);
  }

  private ServerChange memberBirth(String category, String member) {
    return new ServerChange(
        category,
        member,
        ServerChange.Kind.MEMBER_BIRTH,
        "an addition; member birth, not a name change",
        null,
        null,
        false);
  }

  private ServerChange body(String category, String member, String reason) {
    return new ServerChange(category, member, ServerChange.Kind.BODY, reason, null, null, false);
  }

  private static String render(Set<Modifier.Keyword> keywords) {
    List<String> names = new ArrayList<>();
    keywords.forEach(k -> names.add(k.asString()));
    return String.join(", ", names);
  }

  private static String name(Visibility visibility) {
    return visibility == null ? null : visibility.name().toLowerCase(java.util.Locale.ROOT);
  }

  private static String display(MethodSignature signature) {
    return signature.name() + "(" + String.join(",", signature.erasedParamTypes()) + ")";
  }

  private static String simpleName(String fqn) {
    int lastDot = fqn.lastIndexOf('.');
    return lastDot < 0 ? fqn : fqn.substring(lastDot + 1);
  }
}
