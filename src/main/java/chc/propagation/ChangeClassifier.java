package chc.propagation;

import chc.changes.AtomicChange;
import chc.changes.MethodSignature;
import chc.history.Transaction;
import chc.structure.PairMetrics;
import chc.structure.UsedApiMember;
import java.util.List;

/**
 * Classifies one {@link AtomicChange} on a server type as {@link Visibility#HIDDEN} or {@link
 * Visibility#EXPOSING} for one (client, server) pair, by joining the change's structured
 * identity against the pair's used-API surface on {@code (serverFqn, memberName)} —
 * name-only, not full erased signature (the {@link
 * MethodSignature} erasure is syntactic-per-commit, the UAS is {@code SymbolSolver}-
 * resolved; reconciling the two would require giving the classifier a {@code TypeSolver}).
 *
 * <p>Initializer changes (AI/DI/CI/ASI/DSI/CSI) have no direct UAS entry — they are
 * implementation by construction, so the exposure rule's {@code (interface changes) ∨ (implementation changes ∧
 * client accesses implementation)} reduces to just the second disjunct: exposing iff the pair has
 * any implementation-level access at all ({@link PairMetrics#implAccessRatio()} {@code > 0}).
 */
public final class ChangeClassifier {

  public Visibility classify(PairMetrics pair, AtomicChange change) {
    return switch (change) {
      case AtomicChange.AddClass c -> anyMemberOf(pair, c.typeFqn());
      case AtomicChange.DeleteClass c -> anyMemberOf(pair, c.typeFqn());
      case AtomicChange.AddMethod c -> methodVisibility(pair, c.typeFqn(), c.signature());
      case AtomicChange.DeleteMethod c -> methodVisibility(pair, c.typeFqn(), c.signature());
      case AtomicChange.ChangeMethod c ->
          c.interfaceAffecting()
              ? methodVisibility(pair, c.typeFqn(), c.signature())
              : implementationAccessFallback(pair);
      case AtomicChange.LookupChange c -> methodVisibility(pair, c.staticType(), c.signature());
      case AtomicChange.AddField c -> fieldVisibility(pair, c.typeFqn(), c.fieldName());
      case AtomicChange.DeleteField c -> fieldVisibility(pair, c.typeFqn(), c.fieldName());
      case AtomicChange.ChangeFieldInit c -> fieldVisibility(pair, c.typeFqn(), c.fieldName());
      case AtomicChange.ChangeStaticFieldInit c ->
          fieldVisibility(pair, c.typeFqn(), c.fieldName());
      case AtomicChange.AddInstanceInit e -> implementationAccessFallback(pair);
      case AtomicChange.DeleteInstanceInit e -> implementationAccessFallback(pair);
      case AtomicChange.ChangeInstanceInit e -> implementationAccessFallback(pair);
      case AtomicChange.AddStaticInit e -> implementationAccessFallback(pair);
      case AtomicChange.DeleteStaticInit e -> implementationAccessFallback(pair);
      case AtomicChange.ChangeStaticInit e -> implementationAccessFallback(pair);
    };
  }

  /**
   * Reduces one server commit's changes to a single verdict for {@code pair}: any-exposing-wins
   * over the subset of {@code changes} that concern {@code pair.key().server()}.
   */
  public CommitClassification classifyCommit(
      Transaction serverCommit, List<AtomicChange> changes, PairMetrics pair) {
    List<AtomicChange> relevant =
        changes.stream().filter(c -> concernsServer(c, pair.key().server())).toList();
    boolean anyExposing = relevant.stream().anyMatch(c -> classify(pair, c) == Visibility.EXPOSING);
    return new CommitClassification(
        serverCommit.sha(),
        serverCommit.commitTime(),
        anyExposing ? Visibility.EXPOSING : Visibility.HIDDEN,
        relevant);
  }

  private boolean concernsServer(AtomicChange change, String server) {
    return switch (change) {
      case AtomicChange.AddClass c -> c.typeFqn().equals(server);
      case AtomicChange.DeleteClass c -> c.typeFqn().equals(server);
      case AtomicChange.AddMethod c -> c.typeFqn().equals(server);
      case AtomicChange.DeleteMethod c -> c.typeFqn().equals(server);
      case AtomicChange.ChangeMethod c -> c.typeFqn().equals(server);
      case AtomicChange.LookupChange c -> c.staticType().equals(server);
      case AtomicChange.AddField c -> c.typeFqn().equals(server);
      case AtomicChange.DeleteField c -> c.typeFqn().equals(server);
      case AtomicChange.ChangeFieldInit c -> c.typeFqn().equals(server);
      case AtomicChange.ChangeStaticFieldInit c -> c.typeFqn().equals(server);
      case AtomicChange.AddInstanceInit c -> c.typeFqn().equals(server);
      case AtomicChange.DeleteInstanceInit c -> c.typeFqn().equals(server);
      case AtomicChange.ChangeInstanceInit c -> c.typeFqn().equals(server);
      case AtomicChange.AddStaticInit c -> c.typeFqn().equals(server);
      case AtomicChange.DeleteStaticInit c -> c.typeFqn().equals(server);
      case AtomicChange.ChangeStaticInit c -> c.typeFqn().equals(server);
    };
  }

  private Visibility anyMemberOf(PairMetrics pair, String typeFqn) {
    boolean matches = pair.usedApiSurface().stream().anyMatch(m -> serverFqnOf(m).equals(typeFqn));
    return matches ? Visibility.EXPOSING : Visibility.HIDDEN;
  }

  private Visibility methodVisibility(PairMetrics pair, String typeFqn, MethodSignature signature) {
    boolean matches =
        pair.usedApiSurface().stream()
            .anyMatch(
                m ->
                    m instanceof UsedApiMember.MethodLevel ml
                        && ml.serverFqn().equals(typeFqn)
                        && ml.methodName().equals(signature.name()));
    return matches ? Visibility.EXPOSING : Visibility.HIDDEN;
  }

  private Visibility fieldVisibility(PairMetrics pair, String typeFqn, String fieldName) {
    boolean matches =
        pair.usedApiSurface().stream()
            .anyMatch(
                m ->
                    m instanceof UsedApiMember.FieldLevel fl
                        && fl.serverFqn().equals(typeFqn)
                        && fl.fieldName().equals(fieldName));
    return matches ? Visibility.EXPOSING : Visibility.HIDDEN;
  }

  private Visibility implementationAccessFallback(PairMetrics pair) {
    return pair.implAccessRatio() > 0.0 ? Visibility.EXPOSING : Visibility.HIDDEN;
  }

  private String serverFqnOf(UsedApiMember member) {
    return switch (member) {
      case UsedApiMember.TypeLevel t -> t.serverFqn();
      case UsedApiMember.MethodLevel m -> m.serverFqn();
      case UsedApiMember.FieldLevel f -> f.serverFqn();
    };
  }
}
