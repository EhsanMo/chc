package chc.changes;

import com.github.javaparser.ParserConfiguration;

/**
 * Parser setup shared by the snapshot and hierarchy parsers.
 *
 * <p>The validator post-processor (JavaParser 3.27.0 {@code ParserConfiguration$2}) walks the whole
 * AST to reject language-level violations; that walk was roughly half of parse time, and nothing
 * here needs invalid syntax rejected. We keep {@code JAVA_21} rather than {@code RAW}: RAW also
 * turns off {@code yield} lexing, which breaks Java 14+ switch expressions.
 */
public final class ParserSupport {

  private static final String VALIDATOR_PROCESSOR =
      "com.github.javaparser.ParserConfiguration$2";

  private ParserSupport() {}

  /** Sets {@code JAVA_21} and drops only the validator processor; returns the same configuration. */
  public static ParserConfiguration withoutValidation(ParserConfiguration configuration) {
    configuration.setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
    boolean removed =
        configuration
            .getProcessors()
            .removeIf(provider -> VALIDATOR_PROCESSOR.equals(provider.get().getClass().getName()));
    if (!removed) {
      throw new IllegalStateException(
          "JavaParser processor layout changed: validator " + VALIDATOR_PROCESSOR + " not found");
    }
    return configuration;
  }
}
