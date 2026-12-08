package chc.validate;

/**
 * Checks the pipeline's output against three literature calibration constants (Zhong et al.
 * JSS 2023, 8 OSS projects): interface change rate {@code rho}=0.02, operation deletion rate
 * {@code sigma}=0.33, intra-service propagation {@code gamma}=0.02.
 */
public record CalibrationReport(
    double rho,
    Verdict rhoVerdict,
    double sigma,
    Verdict sigmaVerdict,
    double gamma,
    Verdict gammaVerdict) {

  /** A verdict is {@code OUTSIDE_RANGE} past an order-of-magnitude band (&gt;3x or &lt;1/3x). */
  public enum Verdict {
    WITHIN_RANGE,
    OUTSIDE_RANGE,
    INSUFFICIENT_DATA
  }
}
