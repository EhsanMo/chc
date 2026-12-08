package chc.patterns.benchmark;

import chc.patterns.PatternDetector;
import chc.patterns.PatternInstance;
import chc.patterns.PatternRole;
import chc.patterns.PatternType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The labelled ADAPTER/BRIDGE benchmark under {@code src/test/resources/pattern-benchmark}: one
 * directory per case, holding a trimmed copy of real upstream sources and a {@code case.json}
 * (label, status, expected and forbidden instances, source revision, justification). See the
 * README there for the schema.
 *
 * <p>An expected or forbidden instance matches a detected one of the same type whose roles
 * contain the listed classes (a subset match, as {@code scripts/pattern-known-cases}). A case
 * matches its expectation when every {@code expect} instance is found and no {@code forbid}
 * instance is. In an {@code xfail} case only the expectations flagged {@code xfail} may fail.
 *
 * <p>{@link #main} prints every case and, per label, how many cases match their expectation.
 */
public final class PatternBenchmark {

  private static final Set<String> CASE_KEYS =
      Set.of(
          "id", "rule", "label", "status", "statusNote", "source", "expect", "forbid",
          "futureExpect", "futureNote", "justification");
  private static final Set<String> SOURCE_KEYS =
      Set.of("repository", "revision", "tag", "files", "license", "trimming");
  private static final Set<String> EXPECTATION_KEYS = Set.of("type", "roles", "xfail");

  /** The ground-truth label of a case, against the Wikipedia Adapter_pattern/Bridge_pattern pages. */
  public enum Label {
    CONFIRMED_POSITIVE("confirmed-positive"),
    CONFIRMED_NEGATIVE("confirmed-negative"),
    AMBIGUOUS("ambiguous"),
    FALSE_POSITIVE_REGRESSION("false-positive-regression"),
    FALSE_NEGATIVE_REGRESSION("false-negative-regression");

    final String text;

    Label(String text) {
      this.text = text;
    }

    static Label of(String text) {
      for (Label l : values()) {
        if (l.text.equals(text)) {
          return l;
        }
      }
      throw new IllegalArgumentException("unknown label: " + text);
    }
  }

  /** How the current detector is held to a case's expectation. */
  public enum Status {
    /** Must match; a mismatch fails the build. */
    EXPECTED("expected"),
    /** Its {@code xfail}-flagged expectations fail until a scheduled fix; the rest must hold. */
    XFAIL("xfail"),
    /** A real instance the detector does not cover yet (later work); reported, not counted. */
    OUT_OF_SCOPE("out-of-scope"),
    /** Ambiguous ground truth: reported only. */
    OBSERVE("observe");

    final String text;

    Status(String text) {
      this.text = text;
    }

    static Status of(String text) {
      for (Status s : values()) {
        if (s.text.equals(text)) {
          return s;
        }
      }
      throw new IllegalArgumentException("unknown status: " + text);
    }
  }

  /**
   * An instance a case expects or forbids: a type plus a non-empty subset of its roles. {@code
   * xfail} is the reason it is known to fail now, or {@code null}.
   */
  public record Expectation(PatternType type, Map<PatternRole, Set<String>> roles, String xfail) {

    boolean foundIn(List<PatternInstance> found) {
      return found.stream()
          .anyMatch(
              i ->
                  i.type() == type
                      && roles.entrySet().stream()
                          .allMatch(e -> i.classesFor(e.getKey()).containsAll(e.getValue())));
    }

    @Override
    public String toString() {
      return type + " " + roles + (xfail == null ? "" : " (xfail)");
    }
  }

  /** One benchmark case, read from {@code <dir>/case.json}. */
  public record Case(
      String id,
      String rule,
      Label label,
      Status status,
      String statusNote,
      String revision,
      List<Expectation> expect,
      List<Expectation> forbid,
      String justification,
      Path dir) {}

  /** The detector's output on one case, checked against its expectation. */
  public record Outcome(
      Case benchmarkCase,
      List<Expectation> missing,
      List<Expectation> forbiddenFound,
      List<PatternInstance> found) {

    /** Every {@code expect} found and no {@code forbid} found. */
    public boolean matches() {
      return missing.isEmpty() && forbiddenFound.isEmpty();
    }

    /** Failed expectations that are not flagged {@code xfail}. */
    public List<Expectation> hardFailures() {
      return Stream.concat(missing.stream(), forbiddenFound.stream())
          .filter(e -> e.xfail() == null)
          .toList();
    }

    /** PASS/FAIL; XFAIL/XPASS (FAIL if an unflagged expectation fails); OOS-*; REPORTED/NOT-. */
    public String verdict() {
      return switch (benchmarkCase.status()) {
        case EXPECTED -> matches() ? "PASS" : "FAIL";
        case XFAIL -> !hardFailures().isEmpty() ? "FAIL" : matches() ? "XPASS" : "XFAIL";
        case OUT_OF_SCOPE -> matches() ? "OOS-MATCH" : "OOS-MISS";
        case OBSERVE -> matches() ? "REPORTED" : "NOT-REPORTED";
      };
    }

    /** The missing and forbidden instances, plus what was detected on the case's classes. */
    public String explain() {
      StringBuilder sb = new StringBuilder();
      missing.forEach(e -> sb.append("    missing:   ").append(e).append('\n'));
      forbiddenFound.forEach(e -> sb.append("    forbidden: ").append(e).append('\n'));
      Set<String> keys = new LinkedHashSet<>();
      Stream.concat(benchmarkCase.expect().stream(), benchmarkCase.forbid().stream())
          .forEach(e -> e.roles().values().forEach(keys::addAll));
      for (PatternInstance i : found) {
        if (i.roles().values().stream().anyMatch(s -> s.stream().anyMatch(keys::contains))) {
          sb.append("    seen:      ").append(i.type()).append(' ').append(i.roles()).append('\n');
        }
      }
      return sb.toString();
    }
  }

  private PatternBenchmark() {}

  /** The fixture root on the test classpath ({@code target/test-classes/pattern-benchmark}). */
  public static Path defaultRoot() {
    URL url = PatternBenchmark.class.getResource("/pattern-benchmark");
    if (url == null) {
      throw new IllegalStateException("pattern-benchmark is not on the test classpath");
    }
    try {
      return Path.of(url.toURI());
    } catch (URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Every case under {@code root}, sorted by id; a malformed {@code case.json} names its case. */
  public static List<Case> load(Path root) throws IOException {
    ObjectMapper json = new ObjectMapper();
    List<Case> cases = new ArrayList<>();
    try (Stream<Path> dirs = Files.list(root)) {
      for (Path dir : dirs.filter(Files::isDirectory).sorted().toList()) {
        try {
          cases.add(read(json.readTree(dir.resolve("case.json").toFile()), dir));
        } catch (IllegalArgumentException e) {
          throw new IllegalArgumentException(dir.getFileName() + "/case.json: " + e.getMessage(), e);
        }
      }
    }
    return cases;
  }

  private static Case read(JsonNode n, Path dir) {
    onlyKeys(n, CASE_KEYS, "case");
    onlyKeys(n.path("source"), SOURCE_KEYS, "source");
    expectations(n.path("futureExpect")); // documentation only, but well-formed
    Case c =
        new Case(
            n.path("id").asText(),
            n.path("rule").asText(),
            Label.of(n.path("label").asText()),
            Status.of(n.path("status").asText()),
            n.path("statusNote").asText(""),
            n.path("source").path("revision").asText(""),
            expectations(n.path("expect")),
            expectations(n.path("forbid")),
            n.path("justification").asText(""),
            dir);
    boolean flagged =
        Stream.concat(c.expect().stream(), c.forbid().stream()).anyMatch(e -> e.xfail() != null);
    if (flagged != (c.status() == Status.XFAIL)) {
      throw new IllegalArgumentException("xfail flags need status xfail, and status xfail needs one");
    }
    return c;
  }

  private static void onlyKeys(JsonNode node, Set<String> allowed, String where) {
    for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
      String name = names.next();
      if (!allowed.contains(name)) {
        throw new IllegalArgumentException("unknown " + where + " key: " + name);
      }
    }
  }

  private static List<Expectation> expectations(JsonNode array) {
    List<Expectation> out = new ArrayList<>();
    for (JsonNode e : array) {
      onlyKeys(e, EXPECTATION_KEYS, "expectation");
      Map<PatternRole, Set<String>> roles = new EnumMap<>(PatternRole.class);
      for (Iterator<String> names = e.path("roles").fieldNames(); names.hasNext(); ) {
        String role = names.next();
        Set<String> classes = new LinkedHashSet<>();
        e.path("roles").path(role).forEach(c -> classes.add(c.asText()));
        if (classes.isEmpty()) {
          throw new IllegalArgumentException("role " + role + " lists no class");
        }
        roles.put(PatternRole.valueOf(role), classes);
      }
      if (roles.isEmpty()) {
        throw new IllegalArgumentException("an expectation with no roles matches any instance");
      }
      out.add(
          new Expectation(
              PatternType.valueOf(e.path("type").asText()),
              roles,
              e.hasNonNull("xfail") ? e.get("xfail").asText() : null));
    }
    return out;
  }

  /** Runs the detector on the case's directory and checks the expectation. */
  public static Outcome run(Case c) {
    List<PatternInstance> found;
    try {
      found = new PatternDetector().detect(c.dir());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return new Outcome(
        c,
        c.expect().stream().filter(e -> !e.foundIn(found)).toList(),
        c.forbid().stream().filter(e -> e.foundIn(found)).toList(),
        found);
  }

  /** Per label: cases, how many match their expectation, and the verdicts behind the count. */
  public static String summary(List<Outcome> outcomes) {
    StringBuilder sb = new StringBuilder();
    sb.append(String.format("%-27s %5s %6s  %s%n", "label", "cases", "match", "verdicts"));
    for (Label label : Label.values()) {
      List<Outcome> of = outcomes.stream().filter(o -> o.benchmarkCase().label() == label).toList();
      Map<String, Integer> verdicts = new LinkedHashMap<>();
      of.forEach(o -> verdicts.merge(o.verdict(), 1, Integer::sum));
      long match = of.stream().filter(Outcome::matches).count();
      sb.append(
          String.format(
              "%-27s %5d %6s  %s%n",
              label.text, of.size(), label == Label.AMBIGUOUS ? "-" : match, verdicts));
    }
    return sb.toString();
  }

  /** Prints every case and the per-label summary. Optional argument: the fixture root. */
  public static void main(String[] args) throws IOException {
    Path root = args.length > 0 ? Path.of(args[0]) : defaultRoot();
    List<Outcome> outcomes = load(root).stream().map(PatternBenchmark::run).toList();
    for (Outcome o : outcomes) {
      Case c = o.benchmarkCase();
      System.out.printf("%-12s %-7s %-26s %s%n", o.verdict(), c.rule(), c.label().text, c.id());
      if (!o.matches()) {
        System.out.print(o.explain());
      }
    }
    System.out.println();
    System.out.print(summary(outcomes));
  }
}
