package chc.validate;

/** Bundles the three validation checks: does the score beat a plain SLOC baseline, do the
 * pipeline's rates fall within the literature's calibration bands, and how stable are pair
 * rankings across the Δ-window sweep. */
public record ValidationReport(
    SlocBaselineReport slocBaseline,
    CalibrationReport calibration,
    ThresholdSensitivityReport sensitivity) {}
