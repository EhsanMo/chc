package chc.patterns.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import chc.patterns.PatternType;
import chc.patterns.benchmark.PatternBenchmark.Case;
import chc.patterns.benchmark.PatternBenchmark.Expectation;
import chc.patterns.benchmark.PatternBenchmark.Label;
import chc.patterns.benchmark.PatternBenchmark.Outcome;
import chc.patterns.benchmark.PatternBenchmark.Status;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * One test per benchmark case (see {@link PatternBenchmark}). {@code expected} cases must match.
 * {@code xfail} cases must meet every unflagged expectation and still fail a flagged one: once
 * the fix lands (XPASS) the test fails until the flags are dropped and the status is set to
 * {@code expected}. {@code out-of-scope} and {@code observe} cases are skipped with what the
 * detector reported.
 */
class PatternBenchmarkTest {

  private static List<Case> cases() throws IOException {
    return PatternBenchmark.load(PatternBenchmark.defaultRoot());
  }

  @TestFactory
  Stream<DynamicTest> eachCaseMeetsItsStatus() throws IOException {
    return cases().stream()
        .map(c -> DynamicTest.dynamicTest(c.id() + " [" + c.label().text + "]", () -> check(c)));
  }

  private static void check(Case c) {
    Outcome o = PatternBenchmark.run(c);
    switch (c.status()) {
      case EXPECTED ->
          assertThat(o.matches())
              .withFailMessage("%s (%s): %s%n%s", c.id(), c.label().text, c.justification(), o.explain())
              .isTrue();
      case XFAIL -> {
        assertThat(o.hardFailures())
            .withFailMessage("%s: an expectation not flagged xfail fails%n%s", c.id(), o.explain())
            .isEmpty();
        assertThat(o.matches())
            .withFailMessage(
                "%s: XPASS, the xfail expectations now hold; drop the flags and set status to expected",
                c.id())
            .isFalse();
      }
      case OUT_OF_SCOPE, OBSERVE ->
          Assumptions.abort(o.verdict() + " (" + c.status().text + "): " + c.statusNote());
    }
  }

  @Test
  void everyCaseIsLabelledPinnedAndJustified() throws IOException {
    List<Case> cases = cases();

    assertThat(cases).hasSizeGreaterThanOrEqualTo(13);
    assertThat(cases).extracting(Case::label).contains(Label.values());
    for (Case c : cases) {
      assertThat(c.id()).as("id = directory").isEqualTo(c.dir().getFileName().toString());
      assertThat(c.rule()).as(c.id()).isIn("ADAPTER", "BRIDGE");
      assertThat(c.revision()).as(c.id() + " revision").isNotBlank();
      assertThat(c.justification()).as(c.id() + " justification").isNotBlank();
      assertThat(c.label() == Label.AMBIGUOUS).as(c.id() + " ambiguous <=> observe")
          .isEqualTo(c.status() == Status.OBSERVE);
      if (c.status() != Status.EXPECTED) {
        assertThat(c.statusNote()).as(c.id() + " status note").isNotBlank();
      }
      PatternType rule = PatternType.valueOf(c.rule());
      List<Expectation> onRule =
          switch (c.label()) {
            case CONFIRMED_POSITIVE, FALSE_NEGATIVE_REGRESSION, AMBIGUOUS -> c.expect();
            case CONFIRMED_NEGATIVE, FALSE_POSITIVE_REGRESSION -> c.forbid();
          };
      assertThat(onRule).as(c.id() + ": the label needs an expect/forbid of type " + rule)
          .anyMatch(e -> e.type() == rule);
    }
  }

  /** A fixture that does not parse would make every forbid pass vacuously. */
  @Test
  void everyFixtureSourceParsesAsJava21() throws IOException {
    ParserConfiguration configuration = new ParserConfiguration();
    configuration.setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
    JavaParser parser = new JavaParser(configuration);
    for (Case c : cases()) {
      List<Path> sources;
      try (Stream<Path> files = Files.walk(c.dir())) {
        sources = files.filter(p -> p.toString().endsWith(".java")).toList();
      }
      assertThat(sources).as(c.id() + " sources").isNotEmpty();
      for (Path source : sources) {
        ParseResult<CompilationUnit> result = parser.parse(source);
        assertThat(result.isSuccessful()).as(source + " " + result.getProblems()).isTrue();
      }
    }
  }
}
