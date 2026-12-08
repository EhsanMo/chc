package chc.structure;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Accumulates structural coupling metrics for one ordered (client, server) pair while
 * {@link StructuralGraphBuilder} walks the project: {@code uses()}, the used-API surface, the
 * implementation-access ratio, the structural components (n, sumImplAlpha, sumIfaceAlpha, from
 * Hitz &amp; Montazeri Table 6, combined into {@link #cdbc(double)} once a caller supplies interface
 * stability {@code k} from commit history), {@link #instabilityFactor()}, and {@code CA},
 * {@code CM}, {@code MM} and {@code ICP}. {@code relationshipKind} and {@code instabilityFactor}
 * default or zero-initialize and are overwritten exactly once by {@link StructuralGraphBuilder}
 * after every pair's raw counts are collected, matching the existing {@link #clientMethodCount}
 * set-after-construction pattern.
 */
public final class PairMetrics {

  private final PairKey key;
  private final Set<UsedApiMember> usedApiSurface = new LinkedHashSet<>();
  private final Set<UsedApiMember> implementationMembers = new LinkedHashSet<>();
  private final Set<MethodSitePair> methodSitePairs = new LinkedHashSet<>();
  private double sumImplAlpha;
  private double sumIfaceAlpha;
  private int clientMethodCount;
  private RelationshipKind relationshipKind = RelationshipKind.OTHER;
  private int attributeReferenceCount;
  private int methodInvocationCount;
  private int icpWeight;
  private int sendStatementCount;
  private int declaredAttributeTypeCount;
  private final Set<DependencyKind> dependencyKinds = EnumSet.noneOf(DependencyKind.class);
  private double instabilityFactor;
  private double cocc;

  PairMetrics(PairKey key) {
    this.key = key;
  }

  /** Records one resolved member reference into the used-API surface. */
  void recordMemberAccess(UsedApiMember member, boolean isImplementationAccess) {
    usedApiSurface.add(member);
    if (isImplementationAccess) {
      implementationMembers.add(member);
    }
  }

  /** Adds a CDBC relationship-weight contribution to one of the two Table-6 buckets. */
  void addStructuralWeight(double weight, boolean isImplementationAccess) {
    if (isImplementationAccess) {
      sumImplAlpha += weight;
    } else {
      sumIfaceAlpha += weight;
    }
  }

  void setClientMethodCount(int n) {
    this.clientMethodCount = n;
  }

  /** Records one resolved field access toward {@code CA} (volume, not distinct count). */
  void recordAttributeReference() {
    attributeReferenceCount++;
  }

  /** Records one resolved call site toward {@code CM} and {@code ICP} (volume). */
  void recordMethodInvocation(int calleeParameterCount) {
    methodInvocationCount++;
    icpWeight += calleeParameterCount;
  }

  /** Records one distinct (caller, callee) pair toward {@code MM} (breadth). */
  void recordMethodSitePair(MethodSitePair pair) {
    methodSitePairs.add(pair);
  }

  /** Tags this pair's relationship classification, computed once after the AST walk. */
  void setRelationshipKind(RelationshipKind kind) {
    this.relationshipKind = kind;
  }

  /**
   * Adds {@code MPC} send-statements found for this pair in one client class. Counted
   * at enclosing-statement granularity, not call-expression granularity, so it stays a
   * genuine convergent-validity check on {@code CM} rather than a duplicate of it.
   */
  void addSendStatementCount(int count) {
    sendStatementCount += count;
  }

  /** Records one {@code DAC} client attribute declared with the server as its type. */
  void recordDeclaredAttributeType() {
    declaredAttributeTypeCount++;
  }

  /** Records one dependency kind observed between this client and server. */
  void recordDependencyKind(DependencyKind kind) {
    dependencyKinds.add(kind);
  }

  /** Sets {@code IF(c,s)}, computed once after the whole project has been visited. */
  void setInstabilityFactor(double value) {
    this.instabilityFactor = value;
  }

  /** Sets CoCC {@code cocc(c,s)}, the conceptual coupling cosine similarity. */
  void setCocc(double value) {
    this.cocc = value;
  }

  public PairKey key() {
    return key;
  }

  /** Whether this pair has any resolved usage at all. */
  public boolean uses() {
    return !usedApiSurface.isEmpty();
  }

  /** The used API surface: distinct server members the client refers to. */
  public Set<UsedApiMember> usedApiSurface() {
    return Collections.unmodifiableSet(usedApiSurface);
  }

  /** Fraction of the used API surface reached via direct field access, not calls. */
  public double implAccessRatio() {
    return usedApiSurface.isEmpty()
        ? 0.0
        : (double) implementationMembers.size() / usedApiSurface.size();
  }

  /** Structural component: the client's own declared method+constructor count ("n" in Table 6). */
  public int clientMethodCount() {
    return clientMethodCount;
  }

  /** Sum of Table-6 weights for accesses classified as "to implementation". */
  public double sumImplAlpha() {
    return sumImplAlpha;
  }

  /** Sum of Table-6 weights for accesses classified as "to interface". */
  public double sumIfaceAlpha() {
    return sumIfaceAlpha;
  }

  /** This pair's client&rarr;server relationship classification. */
  public RelationshipKind relationshipKind() {
    return relationshipKind;
  }

  /** {@code CA}: count of resolved field accesses (volume, not distinct fields). */
  public int attributeReferenceCount() {
    return attributeReferenceCount;
  }

  /** {@code CM}: count of resolved call sites (volume, not distinct callees). */
  public int methodInvocationCount() {
    return methodInvocationCount;
  }

  /** {@code MM}: distinct (caller, callee) pairs (breadth, not call-site volume). */
  public Set<MethodSitePair> methodSitePairs() {
    return Collections.unmodifiableSet(methodSitePairs);
  }

  /** {@code ICP}: sum of resolved callees' parameter counts across all call sites. */
  public int icpWeight() {
    return icpWeight;
  }

  /** {@code MPC(c,s)}: count of distinct send-statements (Li &amp; Henry). */
  public int mpc() {
    return sendStatementCount;
  }

  /** {@code DAC(c,s)}: count of client attributes declared with type {@code s}. */
  public int dac() {
    return declaredAttributeTypeCount;
  }

  /** {@code DAC'(c,s)}: whether {@code s} is used as an attribute type at all. */
  public boolean dacPrime() {
    return declaredAttributeTypeCount > 0;
  }

  /** The dependency kinds observed between this client and server. */
  public Set<DependencyKind> dependencyKinds() {
    return Collections.unmodifiableSet(dependencyKinds);
  }

  /**
   * {@code IF(c,s)}: this tool's structural operationalization of Sun et al. 2014's
   * pair-granularity instability concept: the fraction of {@code s}'s own declared
   * public+protected interface that {@code c} actually depends on ({@link
   * #usedApiSurface()} size over {@code s}'s interface size). The exact published Sun et
   * al. formula could not be independently verified from available sources;
   * this is a stated approximation, not a verbatim reproduction. 0.0 when {@code s} is outside the analyzed
   * source set (interface size unknown).
   */
  public double instabilityFactor() {
    return instabilityFactor;
  }

  /**
   * CoCC(c,s) — conceptual coupling: cosine similarity of TF-IDF vectors built from
   * identifiers and comments in classes c and s. Range [0.0, 1.0].
   */
  public double cocc() {
    return cocc;
  }

  /**
   * {@code CDBC(c,s)}: Hitz &amp; Montazeri Table 6: {@code min(n, sumImplAlpha +
   * (1-k)*sumIfaceAlpha)}, where {@code k} is {@code s}'s interface stability,
   * supplied by the caller since it requires commit history this class does not have.
   */
  public double cdbc(double k) {
    return Math.min(clientMethodCount, sumImplAlpha + (1 - k) * sumIfaceAlpha);
  }
}
