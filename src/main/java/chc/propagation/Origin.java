package chc.propagation;

/** Whether a server change originated on its own account or is plausibly a ripple from upstream. */
public enum Origin {
  /** No upstream EXPOSING commit in [t − Δ, t] — the server changed on its own account. */
  PRIMARY,
  /** An upstream EXPOSING commit exists in [t − Δ, t] — the change is plausibly a ripple. */
  SECONDARY
}
