package chc.patterns;

/**
 * One detected pattern participation — a **report annotation only**: Vokáč's
 * defect odds ratios (Singleton 2.69, Observer 1.53) mean pattern presence correlates with
 * elevated defect risk, not that it should feed a scoring formula.
 */
public record PatternAnnotation(PatternType type, String typeFqn) {}
