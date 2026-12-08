package chc.changes;

/**
 * The 16 Chianti (Ren, Shah, Tip, Ryder, Chesley — OOPSLA'04) atomic-change categories,
 * as computed by {@link MemberDiffer} (everything except {@link LookupChange}) and
 * {@link DispatchResolver} ({@link LookupChange} only). Each variant carries structured
 * identity (type FQN, {@link MethodSignature}, field name, or initializer index) rather
 * than a pre-formatted display string, so a later step can join it against its own
 * used-API-surface representation however it needs to.
 */
public sealed interface AtomicChange {

  record AddClass(String typeFqn) implements AtomicChange {}

  record DeleteClass(String typeFqn) implements AtomicChange {}

  record AddMethod(String typeFqn, MethodSignature signature) implements AtomicChange {}

  record DeleteMethod(String typeFqn, MethodSignature signature) implements AtomicChange {}

  record ChangeMethod(String typeFqn, MethodSignature signature, boolean interfaceAffecting)
      implements AtomicChange {}

  /** {@code ⟨Y, X.m()⟩}: on runtime type {@code runtimeType}, a call to {@code staticType.m()} now dispatches differently. */
  record LookupChange(String runtimeType, String staticType, MethodSignature signature)
      implements AtomicChange {}

  record AddField(String typeFqn, String fieldName) implements AtomicChange {}

  record DeleteField(String typeFqn, String fieldName) implements AtomicChange {}

  /** CFI — an instance field's initializer expression changed. */
  record ChangeFieldInit(String typeFqn, String fieldName) implements AtomicChange {}

  /** CSFI — a static field's initializer expression changed. */
  record ChangeStaticFieldInit(String typeFqn, String fieldName) implements AtomicChange {}

  record AddInstanceInit(String typeFqn, int index) implements AtomicChange {}

  record DeleteInstanceInit(String typeFqn, int index) implements AtomicChange {}

  record ChangeInstanceInit(String typeFqn, int index) implements AtomicChange {}

  record AddStaticInit(String typeFqn, int index) implements AtomicChange {}

  record DeleteStaticInit(String typeFqn, int index) implements AtomicChange {}

  record ChangeStaticInit(String typeFqn, int index) implements AtomicChange {}
}
