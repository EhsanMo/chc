package chc.history;

import chc.changes.AtomicChangeDiffer;
import chc.changes.ClassSnapshot;
import com.github.javaparser.ast.body.CallableDeclaration;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code k}: interface stability of one server class, estimated from history per Hitz
 * &amp; Montazeri: {@code 1 - (interface-changing commits / total commits)}. "Interface" is
 * this class's own declared public+protected method signatures, public+protected field
 * names, and extends/implements list — a commit is interface-changing when that shape
 * differs before/after, or when the class was added/removed in the commit. Body/initializer
 * edits and private-member changes are implementation-only and never count.
 *
 * <p>Reuses {@link AtomicChangeDiffer#snapshotsFor} rather than the full atomic-change set:
 * Only one class's before/after member shape, not Chianti's 16-category
 * classification.
 */
public final class InterfaceStabilityCalculator {

  private InterfaceStabilityCalculator() {}

  /**
   * {@code k(s)}. Returns {@code 1.0} (assume stable) when history has no commit touching
   * {@code classFqn} — an absence-of-evidence default, not a measured value.
   */
  public static double k(Path repoPath, List<Transaction> history, String classFqn)
      throws IOException {
    List<Transaction> touching = history.stream().filter(t -> t.entities().contains(classFqn)).toList();
    if (touching.isEmpty()) {
      return 1.0;
    }
    int interfaceChanging = 0;
    int counted = 0;
    for (Transaction transaction : touching) {
      AtomicChangeDiffer.Snapshots snapshots = AtomicChangeDiffer.snapshotsFor(repoPath, transaction);
      ClassSnapshot before = snapshots.oldByFqn().get(classFqn);
      ClassSnapshot after = snapshots.newByFqn().get(classFqn);
      if (before == null && after != null) {
        // Pure ADD (unpaired with any prior state): not a maintenance period, excluded from
        // both the numerator and denominator — shared with chc.idc.VolatilityTable#countOne.
        continue;
      }
      counted++;
      if (interfaceChanged(before, after)) {
        interfaceChanging++;
      }
    }
    if (counted == 0) {
      return 1.0;
    }
    return 1.0 - ((double) interfaceChanging / counted);
  }

  /**
   * Whether one commit changed {@code classFqn}'s caller-visible shape. {@code null} on either
   * side (class added or removed) counts as changed. Shared with {@code chc.idc.VolatilityTable}
   * so IDC's {@code c_d} is the numerator of {@code k} by construction, not by convention.
   */
  public static boolean interfaceChanged(ClassSnapshot before, ClassSnapshot after) {
    if (before == null || after == null) {
      return true;
    }
    return !publicShape(before).equals(publicShape(after));
  }

  private static Set<Object> publicShape(ClassSnapshot snapshot) {
    Set<Object> shape = new LinkedHashSet<>();
    for (var entry : snapshot.members().entrySet()) {
      CallableDeclaration<?> callable = entry.getValue();
      if (callable.isPublic() || callable.isProtected()) {
        shape.add(entry.getKey());
      }
    }
    for (ClassSnapshot.FieldSnapshot field : snapshot.fields().values()) {
      if (field.isPublic() || field.isProtected()) {
        shape.add(field.name());
      }
    }
    shape.addAll(snapshot.extendsAndImplements());
    return shape;
  }
}
