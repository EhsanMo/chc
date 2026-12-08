package chc.changes;

import chc.changes.AtomicChange.AddClass;
import chc.changes.AtomicChange.AddField;
import chc.changes.AtomicChange.AddInstanceInit;
import chc.changes.AtomicChange.AddMethod;
import chc.changes.AtomicChange.AddStaticInit;
import chc.changes.AtomicChange.ChangeFieldInit;
import chc.changes.AtomicChange.ChangeInstanceInit;
import chc.changes.AtomicChange.ChangeMethod;
import chc.changes.AtomicChange.ChangeStaticFieldInit;
import chc.changes.AtomicChange.ChangeStaticInit;
import chc.changes.AtomicChange.DeleteClass;
import chc.changes.AtomicChange.DeleteField;
import chc.changes.AtomicChange.DeleteInstanceInit;
import chc.changes.AtomicChange.DeleteMethod;
import chc.changes.AtomicChange.DeleteStaticInit;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure diff of two {@link ClassSnapshot} maps into every Chianti atomic-change category except
 * {@code LC} (that one needs whole-program dispatch resolution — see {@link DispatchResolver}).
 *
 * <p>Adding a method that has a body (i.e. is concrete, not an abstract/interface
 * declaration) always co-emits {@code CM} alongside {@code AM} — the method's body is new code,
 * not merely a new empty slot.
 */
public final class MemberDiffer {

  private static final ClassSnapshot EMPTY_SIDE =
      new ClassSnapshot("", Map.of(), Map.of(), List.of(), List.of(), List.of());

  private MemberDiffer() {}

  /**
   * {@code changes} plus which FQNs need whole-program {@code LC} resolution — {@link
   * DispatchResolver} scopes its resolution to these FQNs and their transitive subclasses,
   * rather than every concrete class in the repo.
   */
  public record Result(List<AtomicChange> changes, Set<String> dispatchRelevantFqns) {}

  public static Result diff(Map<String, ClassSnapshot> oldByFqn, Map<String, ClassSnapshot> newByFqn) {
    List<AtomicChange> changes = new ArrayList<>();
    Set<String> dispatchRelevantFqns = new LinkedHashSet<>();

    Set<String> fqns = new LinkedHashSet<>();
    fqns.addAll(oldByFqn.keySet());
    fqns.addAll(newByFqn.keySet());

    for (String fqn : fqns) {
      ClassSnapshot oldSnapshot = oldByFqn.get(fqn);
      ClassSnapshot newSnapshot = newByFqn.get(fqn);

      if (oldSnapshot == null) {
        changes.add(new AddClass(fqn));
        dispatchRelevantFqns.add(fqn);
      } else if (newSnapshot == null) {
        changes.add(new DeleteClass(fqn));
        dispatchRelevantFqns.add(fqn);
      } else if (!oldSnapshot.extendsAndImplements().equals(newSnapshot.extendsAndImplements())) {
        dispatchRelevantFqns.add(fqn);
      }

      diffMembers(
          fqn,
          oldSnapshot == null ? withFqn(EMPTY_SIDE, fqn) : oldSnapshot,
          newSnapshot == null ? withFqn(EMPTY_SIDE, fqn) : newSnapshot,
          changes,
          dispatchRelevantFqns);
    }

    return new Result(changes, dispatchRelevantFqns);
  }

  private static ClassSnapshot withFqn(ClassSnapshot template, String fqn) {
    return new ClassSnapshot(
        fqn,
        template.members(),
        template.fields(),
        template.instanceInitializers(),
        template.staticInitializers(),
        template.extendsAndImplements());
  }

  private static void diffMembers(
      String fqn,
      ClassSnapshot oldSnapshot,
      ClassSnapshot newSnapshot,
      List<AtomicChange> changes,
      Set<String> dispatchRelevantFqns) {
    Set<MethodSignature> signatures = new LinkedHashSet<>();
    signatures.addAll(oldSnapshot.members().keySet());
    signatures.addAll(newSnapshot.members().keySet());
    for (MethodSignature signature : signatures) {
      CallableDeclaration<?> oldMember = oldSnapshot.members().get(signature);
      CallableDeclaration<?> newMember = newSnapshot.members().get(signature);
      if (oldMember == null) {
        changes.add(new AddMethod(fqn, signature));
        if (hasBody(newMember)) {
          changes.add(new ChangeMethod(fqn, signature, true));
        }
        dispatchRelevantFqns.add(fqn);
      } else if (newMember == null) {
        changes.add(new DeleteMethod(fqn, signature));
        dispatchRelevantFqns.add(fqn);
      } else {
        if (!canonicalText(oldMember).equals(canonicalText(newMember))) {
          boolean interfaceAffecting = !modifiersOf(oldMember).equals(modifiersOf(newMember));
          changes.add(new ChangeMethod(fqn, signature, interfaceAffecting));
        }
        if (!modifiersOf(oldMember).equals(modifiersOf(newMember))) {
          dispatchRelevantFqns.add(fqn);
        }
      }
    }

    Set<String> fieldNames = new LinkedHashSet<>();
    fieldNames.addAll(oldSnapshot.fields().keySet());
    fieldNames.addAll(newSnapshot.fields().keySet());
    for (String name : fieldNames) {
      ClassSnapshot.FieldSnapshot oldField = oldSnapshot.fields().get(name);
      ClassSnapshot.FieldSnapshot newField = newSnapshot.fields().get(name);
      if (oldField == null) {
        changes.add(new AddField(fqn, name));
      } else if (newField == null) {
        changes.add(new DeleteField(fqn, name));
      } else if (oldField.isStatic() != newField.isStatic()
          || !Objects.equals(oldField.initializerCanonical(), newField.initializerCanonical())) {
        changes.add(
            newField.isStatic()
                ? new ChangeStaticFieldInit(fqn, name)
                : new ChangeFieldInit(fqn, name));
      }
    }

    diffInitializers(
        fqn,
        oldSnapshot.instanceInitializers(),
        newSnapshot.instanceInitializers(),
        changes,
        true);
    diffInitializers(
        fqn, oldSnapshot.staticInitializers(), newSnapshot.staticInitializers(), changes, false);
  }

  private static void diffInitializers(
      String fqn,
      List<InitializerDeclaration> oldBlocks,
      List<InitializerDeclaration> newBlocks,
      List<AtomicChange> changes,
      boolean instance) {
    int shared = Math.min(oldBlocks.size(), newBlocks.size());
    for (int i = 0; i < shared; i++) {
      if (!canonicalText(oldBlocks.get(i)).equals(canonicalText(newBlocks.get(i)))) {
        changes.add(
            instance ? new ChangeInstanceInit(fqn, i) : new ChangeStaticInit(fqn, i));
      }
    }
    for (int i = shared; i < oldBlocks.size(); i++) {
      changes.add(instance ? new DeleteInstanceInit(fqn, i) : new DeleteStaticInit(fqn, i));
    }
    for (int i = shared; i < newBlocks.size(); i++) {
      changes.add(instance ? new AddInstanceInit(fqn, i) : new AddStaticInit(fqn, i));
    }
  }

  private static boolean hasBody(CallableDeclaration<?> callable) {
    if (callable instanceof MethodDeclaration method) {
      return method.getBody().isPresent();
    }
    return true; // constructors always have a body
  }

  private static Set<Modifier.Keyword> modifiersOf(CallableDeclaration<?> callable) {
    Set<Modifier.Keyword> keywords = new LinkedHashSet<>();
    for (Modifier modifier : callable.getModifiers()) {
      keywords.add(modifier.getKeyword());
    }
    return keywords;
  }

  private static String canonicalText(com.github.javaparser.ast.Node node) {
    com.github.javaparser.ast.Node clone = node.clone();
    clone.walk(com.github.javaparser.ast.Node::removeComment);
    return clone.toString();
  }

}
