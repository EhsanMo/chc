package chc.patterns;

/**
 * Per (pattern, role) observational finding: does occupying role {@code R} of pattern {@code P}
 * change how much a server absorbs? <b>Not a scoring input</b> — excludes design-pattern
 * participation from every score, and reports an observed association, not a score term.
 *
 * <p>Population: pairs whose server holds role {@code R} in some instance of {@code P}.
 * Control: pairs whose server holds no role in any instance, matched on server SLOC
 * (nearest-neighbour within ±20%).
 *
 * @param pattern       the pattern type
 * @param role          the role within the pattern
 * @param populationN   number of pairs in the population group
 * @param controlN      number of pairs in the SLOC-matched control group
 * @param popMedianAbsorption  median primary absorption rate for the population
 * @param popIqrAbsorption     IQR of primary absorption rate for the population
 * @param ctrlMedianAbsorption median primary absorption rate for the control
 * @param ctrlIqrAbsorption    IQR of primary absorption rate for the control
 * @param mannWhitneyU  Mann-Whitney U statistic (smaller of U1, U2)
 * @param cliffsDelta   Cliff's δ effect size
 * @param verdict       Verdict values: PREDICTIVE, SIZE_CONFOUNDED, NO_SIGNAL, or INSUFFICIENT_EVIDENCE
 */
public record PatternEffect(
    PatternType pattern,
    PatternRole role,
    int populationN,
    int controlN,
    Double popMedianAbsorption,
    Double popIqrAbsorption,
    Double ctrlMedianAbsorption,
    Double ctrlIqrAbsorption,
    Double mannWhitneyU,
    Double cliffsDelta,
    String verdict) {}
