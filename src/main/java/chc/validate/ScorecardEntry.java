package chc.validate;

/**
 * One predictor's full scorecard row: {@code rho} (Spearman vs. exposure rate), {@code auc} (as a
 * binary classifier of "client co-changed at least once"), {@code direction} ({@code +1} when
 * higher metric values predict co-change, {@code -1} when lower values predict it — judged by
 * {@code max(auc, 1-auc)}), {@code aucGivenSloc} (AUC after rank-based residualization on
 * SLOC — "the honest column", {@code null} for the SLOC self-row), {@code precisionAtThreshold}/
 * {@code recallAtThreshold} (null when the source publishes no threshold for this metric — true
 * for every predictor in the catalogue except the Mo et al. co-change threshold, which isn't scored
 * here since hotspot findings are graph-shaped, not a per-pair continuous predictor),
 * {@code deltaStability} (1 minus the AUC range across the Δ sweep, {@link Double#NaN} if fewer
 * than 2 windows yielded a defined AUC), {@code n} (pairs scored for this metric), and
 * {@code verdict}.
 */
public record ScorecardEntry(
    String name,
    double rho,
    double auc,
    int direction,
    Double aucGivenSloc,
    Double precisionAtThreshold,
    Double recallAtThreshold,
    double deltaStability,
    int n,
    Verdict verdict) {}
