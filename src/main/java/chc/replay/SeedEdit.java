package chc.replay;

import chc.changes.AtomicChange;
import chc.changes.AtomicChangeDiffer.Snapshots;
import chc.changes.ClassSnapshot;
import chc.changes.ClassSnapshot.FieldSnapshot;
import chc.changes.MemberDiffer;
import chc.changes.MethodSignature;
import com.github.javaparser.ast.AccessSpecifier;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** The isolated API edit shown for one commit; declarations contain no body or initializer. */
record SeedEdit(String type, String member, String before, String after) {

  static SeedEdit firstIn(Snapshots snapshots) {
    for (AtomicChange change :
        MemberDiffer.diff(snapshots.oldByFqn(), snapshots.newByFqn()).changes()) {
      SeedEdit seed = switch (change) {
        case AtomicChange.DeleteMethod m -> method(snapshots, m.typeFqn(), m.signature());
        case AtomicChange.ChangeMethod m -> method(snapshots, m.typeFqn(), m.signature());
        case AtomicChange.DeleteField f -> field(snapshots, f.typeFqn(), f.fieldName());
        default -> null;
      };
      if (seed != null) {
        return seed;
      }
    }
    // Chianti has no category for a field whose only change is its type or visibility.
    for (ClassSnapshot oldType : snapshots.oldByFqn().values()) {
      for (String name : oldType.fields().keySet()) {
        SeedEdit seed = field(snapshots, oldType.typeFqn(), name);
        if (seed != null) {
          return seed;
        }
      }
    }
    return null;
  }

  private static SeedEdit method(Snapshots snapshots, String type, MethodSignature signature) {
    ClassSnapshot oldType = snapshots.oldByFqn().get(type);
    ClassSnapshot newType = snapshots.newByFqn().get(type);
    if (oldType == null || newType == null || !oldType.typeFqn().equals(type)) {
      return null;
    }
    CallableDeclaration<?> before = oldType.members().get(signature);
    if (before == null) {
      return null;
    }
    CallableDeclaration<?> after = newType.members().get(signature);
    if (after == null) {
      // An erased parameter change appears as a deletion and an addition. Pair them only
      // when there is exactly one unmatched declaration of this name on each side.
      List<MethodSignature> removed = unmatched(oldType, newType, signature.name());
      List<MethodSignature> added = unmatched(newType, oldType, signature.name());
      if (removed.size() == 1 && added.size() == 1) {
        after = newType.members().get(added.getFirst());
      }
    }
    AccessSpecifier oldAccess = access(oldType, before);
    AccessSpecifier newAccess = access(newType, after);
    if (oldAccess == AccessSpecifier.PRIVATE
        && (newAccess == null || newAccess == AccessSpecifier.PRIVATE)) {
      return null;
    }
    String oldDeclaration = declaration(before, oldAccess);
    String newDeclaration = after == null ? null : declaration(after, newAccess);
    return oldDeclaration.equals(newDeclaration) ? null
        : new SeedEdit(type, signature.name(), oldDeclaration, newDeclaration);
  }

  private static List<MethodSignature> unmatched(
      ClassSnapshot from, ClassSnapshot other, String name) {
    return from.members().keySet().stream()
        .filter(s -> s.name().equals(name) && !other.members().containsKey(s))
        .toList();
  }

  private static AccessSpecifier access(ClassSnapshot type, CallableDeclaration<?> method) {
    if (method == null) {
      return null;
    }
    AccessSpecifier access = method.getAccessSpecifier();
    return access == AccessSpecifier.NONE && type.isInterface() ? AccessSpecifier.PUBLIC : access;
  }

  private static String declaration(CallableDeclaration<?> member, AccessSpecifier access) {
    StringBuilder header = new StringBuilder();
    if (access != AccessSpecifier.NONE) {
      header.append(access.asString()).append(' ');
    }
    if (member instanceof MethodDeclaration method && method.isStatic()) {
      header.append("static ");
    }
    if (!member.getTypeParameters().isEmpty()) {
      header.append(member.getTypeParameters().stream()
          .map(Object::toString).collect(Collectors.joining(", ", "<", "> ")));
    }
    if (member instanceof MethodDeclaration method) {
      header.append(method.getType()).append(' ');
    }
    header.append(member.getNameAsString()).append(member.getParameters().stream()
        .map(p -> p.getType() + (p.isVarArgs() ? "..." : ""))
        .collect(Collectors.joining(", ", "(", ")")));
    if (!member.getThrownExceptions().isEmpty()) {
      header.append(member.getThrownExceptions().stream()
          .map(Object::toString).collect(Collectors.joining(", ", " throws ", "")));
    }
    return header.toString();
  }

  private static SeedEdit field(Snapshots snapshots, String type, String name) {
    ClassSnapshot oldType = snapshots.oldByFqn().get(type);
    ClassSnapshot newType = snapshots.newByFqn().get(type);
    if (oldType == null || newType == null || !oldType.typeFqn().equals(type)) {
      return null;
    }
    FieldSnapshot before = oldType.fields().get(name);
    FieldSnapshot after = newType.fields().get(name);
    if (before == null || (before.isPrivate() && (after == null || after.isPrivate()))) {
      return null;
    }
    String oldDeclaration = declaration(oldType, before);
    String newDeclaration = after == null ? null : declaration(newType, after);
    return Objects.equals(oldDeclaration, newDeclaration) ? null
        : new SeedEdit(type, name, oldDeclaration, newDeclaration);
  }

  private static String declaration(ClassSnapshot type, FieldSnapshot field) {
    String access = field.isPrivate() ? "private "
        : field.isPublic() || type.isInterface() ? "public "
        : field.isProtected() ? "protected " : "";
    String storage = field.isStatic() || type.isInterface() ? "static " : "";
    return access + storage + field.declaredType() + " " + field.name();
  }

  Set<String> identifiers() {
    String simpleType = type.substring(type.lastIndexOf('.') + 1);
    return member.equals(simpleType) ? Set.of(member) : Set.of(member, simpleType);
  }
}
