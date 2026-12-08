package chc.classmetrics;

/**
 * Class-level metrics for one class: Chidamber &amp; Kemerer's CBO, RFC, LCOM, WMC, NOC and DIT,
 * plus the complementary coupling, stability, abstractness and API-surface measures.
 * Reported, not scored. RFC is excluded as a coupling signal (size and coupling in one number), and
 * WMC, NOC and DIT are treated as size and length controls, not coupling measures. The pairwise
 * design-stability output ({@code PDS}) lives separately in {@link PairwiseDesignStability}, since
 * it is per-(client,server) pair, not per-class. The system-level {@code CF} scalar is reported once
 * per repo as a descriptor; see {@link chc.report.AuditReport}.
 *
 * @param cbo {@code CBO(c)}: distinct in-project classes coupled to {@code c}.
 * @param cboPrime {@code CBO'(c)}: {@code cbo} minus inheritance-classified pairs.
 * @param rfc {@code RFC(c)}: reported, never scored.
 * @param lcom {@code LCOM(c)}: Chidamber &amp; Kemerer's original LCOM1.
 * @param wmc {@code WMC(c)}: declared method count (unweighted).
 * @param wmc_cc {@code WMC_cc(c)}: McCabe-weighted WMC, per-method cyclomatic complexity summed
 *     across all declared methods. A direct test of whether the unweighted {@code WMC} loses
 *     signal by ignoring per-method branching.
 * @param noc {@code NOC(c)}: count of direct subclasses.
 * @param dit {@code DIT(c)}: inheritance depth to the analyzed source set's edge.
 * @param ce {@code Ce(c)} (efferent coupling) = fan-out: distinct classes {@code c} depends on.
 *     Reported once for both measures, which name the same directed degree.
 * @param ca {@code Ca(c)} (afferent coupling) = fan-in: distinct classes depending on {@code c}.
 * @param instability {@code I(c) = Ce/(Ce+Ca)}, {@code 0.0} when {@code Ce+Ca == 0}.
 * @param dlre {@code DLRE_c}: this tool's structural proxy for Yau &amp; Collofello's design-level
 *     ripple effect: {@code Σ IF(client, c)} over {@code c}'s direct clients (the instability
 *     factor, summed). Not a verified reproduction of the original variable-level formula (pre-OO,
 *     "logical relevance" between variables).
 * @param ds {@code DS_c = 1/(1+DLRE_c)}.
 * @param abstractness {@code s}'s own kind: interface, abstract class, or concrete.
 * @param publicApiSurface {@code c}'s own declared {@code public} methods, constructors, and fields
 *     (exported members only, narrower than the interface size, which also counts
 *     {@code protected}).
 * @param d {@code D(c) = |A + I − 1|}: Martin's distance from the main sequence. Completes the
 *     instability and abstractness measures: both inputs already exist in this record, so {@code d}
 *     is a derivation, not a new extraction. A class far off the main sequence is either a rigid
 *     concrete hub or a useless abstraction, and both should absorb badly.
 */
public record ClassMetrics(
    String classFqn,
    int cbo,
    int cboPrime,
    int rfc,
    int lcom,
    int wmc,
    int wmc_cc,
    int noc,
    int dit,
    int ce,
    int ca,
    double instability,
    double dlre,
    double ds,
    Abstractness abstractness,
    int publicApiSurface,
    double d) {}
