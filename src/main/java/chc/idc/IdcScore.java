package chc.idc;

/**
 * IDC for one entity, on both sides of its edges.
 *
 * <p>Client side:
 *
 * <ul>
 *   <li>{@code idc} &mdash; what {@code c} is exposed to: {@code &Sigma; v_hat(d)&middot;kappa}
 *       over its outgoing edges.
 *   <li>{@code shield} &mdash; what {@code c} would <em>additionally</em> be exposed to if every
 *       abstraction it uses were replaced by the concrete subtypes behind it (the GoF
 *       "program to an interface" counterfactual).
 *   <li>{@link #counterfactual()} {@code = idc + shield}; {@link #decoupling()} {@code =
 *       shield / counterfactual} &mdash; the share of {@code c}'s potential exposure that its
 *       abstractions absorb.
 * </ul>
 *
 * <p>Server side: {@code absorbed} &mdash; the shield this entity provides to <em>its</em>
 * clients, summed. Non-zero only for a type with subtypes; credits an interface for the
 * propagation it prevents, which a client-side sum can never show.
 *
 * <p>{@code idcUsage}: {@code idc} weighted further by how much of each
 * server's surface the edge actually reaches ({@code log1p(usedSurfaceSize)}) &mdash; the
 * ingredient that makes {@code cdbc}/{@code usedApiSurfaceSize} beat plain {@code idcEdgeRisk}.
 *
 * <p>{@link #net()}: {@code idc} scaled down by how much of it {@link
 * #decoupling()} already absorbs &mdash; combines the plain-{@code idc} signal with the
 * inverted-{@code idcDecoupling} signal into one number.
 *
 * @param clientFqn the entity
 * @param outDegree number of outgoing edges {@code clientFqn} has
 * @param idc {@code &Sigma; v_hat(d) &middot; kappa(tau(c&rarr;d))} &mdash; IDC definition
 * @param idcUnweighted {@code &Sigma; v_hat(d)} &mdash; unweighted IDC definition, {@code kappa == 1}
 * @param shield {@code &Sigma;} over non-subtype edges {@code c&rarr;d} of {@code kappa(c&rarr;d)
 *     &middot; &Sigma; v_hat(i)} for every transitive subtype {@code i} of {@code d} that
 *     {@code c} does not itself depend on (and is not)
 * @param absorbed {@code &Sigma;} over clients {@code c} of this entity of the shield term
 *     {@code c}'s edge to it contributed
 * @param idcUsage {@code &Sigma; v_hat(d) &middot; kappa(tau(c&rarr;d)) &middot;
 *     log1p(usedSurfaceSize(c&rarr;d))} &mdash; IDC definition, weighted by used-surface intensity
 */
public record IdcScore(
    String clientFqn,
    int outDegree,
    double idc,
    double idcUnweighted,
    double shield,
    double absorbed,
    double idcUsage) {

  /** {@code idc + shield}: exposure with every used abstraction collapsed to its subtypes. */
  public double counterfactual() {
    return idc + shield;
  }

  /**
   * {@code shield / counterfactual} in {@code [0, 1)}; {@code 0} when nothing could be shielded,
   * {@code NaN} when the volatility table had no history (honest-null, same as {@code idc}).
   */
  public double decoupling() {
    double cf = counterfactual();
    if (Double.isNaN(cf)) {
      return Double.NaN;
    }
    return cf > 0.0 ? shield / cf : 0.0;
  }

  /**
   * {@code idc &middot; (1 - decoupling)}: exposure net of what {@code c}'s own abstractions
   * already absorb. {@code NaN} when {@link #decoupling()} is (no history for this entity).
   */
  public double net() {
    return idc * (1.0 - decoupling());
  }
}
