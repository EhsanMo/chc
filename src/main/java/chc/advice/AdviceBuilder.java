package chc.advice;

import chc.validate.Statistics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Turns the metrics already written to an audit directory ({@code audit.json},
 * {@code graph.jsonl}) into ranked refactoring cards. Reads only: no analysis is re-run.
 *
 * <p>Percentile thresholds are repo-relative over the non-test classes. Balance score per class:
 * {@code strength * volatility * (0.5 + 0.5 * distance)}, where strength is the percentile rank of
 * {@code max(ca, outDegree)}, volatility is the matched {@code vHat} (0 if unmatched) and distance
 * is the share of incoming structural edges from a different package. Ranking priority uses the same
 * product with volatility floored at {@value #VOLATILITY_FLOOR}, plus small bonuses per diagnosis and
 * hotspot flag. Accessor-only (data) classes get no GOD_CLASS or WIDE_API diagnosis. Only classes in
 * {@code classMetrics} or {@code idc} get cards, plus packages flagged PACKAGE_CYCLE (strength 0, no
 * metric evidence); digest-only entities (deleted classes) are dropped.
 */
public final class AdviceBuilder {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final double HUB_VHAT_MIN = 0.4;
  /** rfc at most this multiple of wmc: the class calls almost nothing outside itself (a DTO/bean). */
  private static final double DATA_CLASS_RFC_PER_WMC = 1.15;
  /**
   * Mean cyclomatic complexity per method (wmc_cc / wmc) at most this: near-trivial accessors. Above 1.5
   * because generated equals/hashCode/toString lift a real bean to about 1.5.
   */
  private static final double DATA_CLASS_MAX_MEAN_COMPLEXITY = 1.6;
  private static final Set<String> TEST_PACKAGE_SEGMENTS =
      Set.of("test", "tests", "mock", "mocks", "stub", "stubs", "testutil", "fixtures");
  /** Stable code still costs something to change: priority never multiplies by less than this. */
  private static final double VOLATILITY_FLOOR = 0.25;

  /** Diagnosis codes, each with the refactoring move it suggests and the holdout metrics it cites. */
  enum Code {
    GOD_CLASS(
        "Extract Class: split into cohesive groups of methods/fields",
        "lcom", "wmc", "rfc", "cbo"),
    UNSTABLE_HUB(
        "Put a small stable interface in front; keep the volatile parts behind it",
        "ca"),
    WIDE_API(
        "Interface segregation / move members to the features that own them",
        "usedApiSurfaceSize", "ca"),
    UNSHIELDED_CLIENT(
        "Introduce a facade/port so upstream changes are absorbed",
        "idc"),
    HIDDEN_COUPLING(
        "Make the dependency explicit or merge the duplicated knowledge",
        "cocc"),
    PACKAGE_CYCLE(
        "Break the cycle: move the shared type down a layer or invert one dependency");

    final String move;
    final List<String> citedMetrics;

    Code(String move, String... citedMetrics) {
      this.move = move;
      this.citedMetrics = List.of(citedMetrics);
    }
  }

  public AdviceReport build(Path auditDir) throws IOException {
    JsonNode audit = JSON.readTree(auditDir.resolve("audit.json").toFile());
    String repo = repoName(auditDir, audit);

    Map<String, JsonNode> classes = byKey(audit.path("classMetrics"), "classFqn");
    Map<String, JsonNode> idc = byKey(audit.path("idc"), "clientFqn");
    Map<String, JsonNode> digest = byKey(audit.path("hotspotDigest"), "entity");
    Set<String> classFqns = new HashSet<>();
    for (JsonNode c : audit.path("classMetrics")) {
      classFqns.add(c.path("classFqn").asText(""));
    }
    Map<String, Set<String>> fqnsBySimple = new HashMap<>();
    Map<String, Double> vHatByFqn = new HashMap<>();
    for (JsonNode v : audit.path("volatility")) {
      String fqn = v.path("fqn").asText("");
      if (fqn.isEmpty()) {
        continue;
      }
      vHatByFqn.put(fqn, numOrNull(v, "vHat"));
      if (!classFqns.contains(fqn)) {
        fqnsBySimple.computeIfAbsent(simpleName(fqn), k -> new LinkedHashSet<>()).add(fqn);
      }
    }
    // Exact fqn first; otherwise the volatility entry with the same simple name, if exactly one
    // exists (a renamed package). Entries that are themselves classes of this audit do not take part.
    // An ambiguous simple name stays unmatched.
    Function<String, Double> vHat =
        fqn -> {
          if (vHatByFqn.containsKey(fqn)) {
            return vHatByFqn.get(fqn);
          }
          Set<String> same = fqnsBySimple.getOrDefault(simpleName(fqn), Set.of());
          return same.size() == 1 ? vHatByFqn.get(same.iterator().next()) : null;
        };

    List<String> predictive = new ArrayList<>();
    for (JsonNode s : audit.path("scorecardHoldout")) {
      if ("PREDICTIVE".equals(s.path("verdict").asText())) {
        predictive.add(s.path("name").asText());
      }
    }
    Set<String> predictiveSet = Set.copyOf(predictive);

    Population cboP = Population.of(values(classes.values(), "cbo"));
    Population rfcP = Population.of(values(classes.values(), "rfc"));
    Population lcomP = Population.of(values(classes.values(), "lcom"));
    Population wmcP = Population.of(values(classes.values(), "wmc"));
    Population caP = Population.of(values(classes.values(), "ca"));
    Population pasP = Population.of(values(classes.values(), "publicApiSurface"));
    Population ceP = Population.of(values(classes.values(), "ce"));
    Population idcNetP = Population.of(values(idc.values(), "idcNet"));
    Population outDegP = Population.of(values(idc.values(), "outDegree"));
    List<Double> strengthValues = new ArrayList<>();
    for (String fqn : classes.keySet()) {
      strengthValues.add(Math.max(num(classes.get(fqn), "ca"), num(idc.get(fqn), "outDegree")));
    }
    Population strengthP = Population.of(strengthValues);

    Map<String, int[]> dependents = dependents(auditDir.resolve("graph.jsonl"));

    Set<String> entities = new LinkedHashSet<>();
    entities.addAll(classes.keySet());
    entities.addAll(idc.keySet());
    Set<String> packages = new HashSet<>();
    for (String fqn : classes.keySet()) {
      packages.add(packageOf(fqn));
    }
    for (String entity : digest.keySet()) {
      if (packages.contains(entity)) {
        entities.add(entity);
      }
    }

    List<AdviceReport.Card> cards = new ArrayList<>();
    for (String fqn : entities) {
      JsonNode cm = classes.get(fqn);
      JsonNode ic = idc.get(fqn);
      JsonNode dg = digest.get(fqn);
      boolean isPackage = cm == null && ic == null;
      Double vh = isPackage ? null : vHat.apply(fqn);
      List<String> flags = dg == null ? List.of() : texts(dg.path("flags"));
      double ca = num(cm, "ca");
      double outDeg = num(ic, "outDegree");

      List<Code> codes = new ArrayList<>();
      // Accessor-only classes have huge LCOM and a wide API by construction; not a refactoring target.
      boolean dataClass = cm != null && isDataClass(cm);
      if (cm != null && !dataClass) {
        if (atLeast(num(cm, "lcom"), lcomP, 0.95)
            && (atLeast(num(cm, "wmc"), wmcP, 0.9) || atLeast(num(cm, "rfc"), rfcP, 0.9))
            && atLeast(num(cm, "cbo"), cboP, 0.75)) {
          codes.add(Code.GOD_CLASS);
        }
        if (atLeast(num(cm, "publicApiSurface"), pasP, 0.95) && atLeast(ca, caP, 0.75)) {
          codes.add(Code.WIDE_API);
        }
      }
      if (cm != null && atLeast(ca, caP, 0.9) && vh != null && vh >= HUB_VHAT_MIN) {
        codes.add(Code.UNSTABLE_HUB);
      }
      if (ic != null
          && atLeast(num(ic, "idcNet"), idcNetP, 0.9)
          && atLeast(outDeg, outDegP, 0.9)
          && num(ic, "idcShield") == 0
          && num(ic, "idcAbsorbed") == 0) {
        codes.add(Code.UNSHIELDED_CLIENT);
      }
      if (!isPackage && flags.contains("MODULARITY_VIOLATION")) {
        codes.add(Code.HIDDEN_COUPLING);
      }
      if (flags.contains("PACKAGE_CYCLE")) {
        codes.add(Code.PACKAGE_CYCLE);
      }
      if (codes.isEmpty()) {
        continue;
      }

      double strength = isPackage ? 0.0 : strengthP.rank(Math.max(ca, outDeg));
      double volatility = vh == null ? 0.0 : vh;
      int[] deps = dependents.get(fqn);
      double distance = deps == null || deps[0] == 0 ? 0.0 : (double) deps[1] / deps[0];
      double score = strength * volatility * (0.5 + 0.5 * distance);
      double urgency =
          strength * (VOLATILITY_FLOOR + (1 - VOLATILITY_FLOOR) * volatility) * (0.5 + 0.5 * distance);
      double priority = urgency + 0.1 * codes.size() + 0.05 * flags.size();

      // A diagnosis taken only from a hotspot flag (HIDDEN_COUPLING, PACKAGE_CYCLE) cites no holdout metric.
      boolean citesPredictive =
          codes.stream()
              .filter(c -> c != Code.HIDDEN_COUPLING && c != Code.PACKAGE_CYCLE)
              .flatMap(c -> c.citedMetrics.stream())
              .anyMatch(predictiveSet::contains);
      boolean manyFlags = flags.size() >= 2;
      String confidence =
          citesPredictive && manyFlags ? "high" : (citesPredictive || manyFlags ? "medium" : "low");

      Map<String, Double> percentiles = new LinkedHashMap<>();
      if (cm != null) {
        percentiles.put("cbo", cboP.rank(num(cm, "cbo")));
        percentiles.put("rfc", rfcP.rank(num(cm, "rfc")));
        percentiles.put("lcom", lcomP.rank(num(cm, "lcom")));
        percentiles.put("wmc", wmcP.rank(num(cm, "wmc")));
        percentiles.put("ca", caP.rank(ca));
        percentiles.put("ce", ceP.rank(num(cm, "ce")));
        percentiles.put("publicApiSurface", pasP.rank(num(cm, "publicApiSurface")));
      }
      if (ic != null) {
        percentiles.put("idcNet", idcNetP.rank(num(ic, "idcNet")));
        percentiles.put("outDegree", outDegP.rank(outDeg));
      }

      cards.add(
          new AdviceReport.Card(
              fqn,
              isPackage ? "package" : "class",
              codes.stream().map(c -> new AdviceReport.Diagnosis(c.name(), c.move)).toList(),
              new AdviceReport.Evidence(
                  numOrNull(cm, "cbo"),
                  numOrNull(cm, "rfc"),
                  numOrNull(cm, "lcom"),
                  numOrNull(cm, "wmc"),
                  numOrNull(cm, "ca"),
                  numOrNull(cm, "ce"),
                  numOrNull(cm, "publicApiSurface"),
                  vh,
                  numOrNull(ic, "idcNet"),
                  numOrNull(ic, "outDegree"),
                  percentiles),
              flags,
              new AdviceReport.Balance(strength, volatility, distance, score),
              priority,
              confidence));
    }

    cards.sort(
        Comparator.comparingDouble(AdviceReport.Card::priority)
            .reversed()
            .thenComparing(AdviceReport.Card::entity));
    return new AdviceReport(repo, predictive, cards);
  }

  /** Sorted sample of one metric; thresholds use the same interpolation as the other audit stats. */
  private record Population(double[] sorted) {

    static Population of(Collection<Double> values) {
      double[] arr = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
      return new Population(arr);
    }

    double threshold(double p) {
      return sorted.length == 0 ? Double.POSITIVE_INFINITY : Statistics.percentile(sorted, p);
    }

    /** Share of the population at or below {@code x}, in [0, 1]. */
    double rank(double x) {
      if (sorted.length == 0) {
        return 0.0;
      }
      int lo = 0;
      int hi = sorted.length;
      while (lo < hi) {
        int mid = (lo + hi) >>> 1;
        if (sorted[mid] <= x) {
          lo = mid + 1;
        } else {
          hi = mid;
        }
      }
      return (double) lo / sorted.length;
    }
  }

  /**
   * Test, mock and benchmark code is not advised on and does not shape the percentiles: a test-like
   * name in any segment after the package (nested classes), a test-like package segment, or gatling.
   */
  static boolean isExcluded(String fqn) {
    if (fqn.startsWith("gatling.")) {
      return true;
    }
    String pkg = packageOf(fqn);
    for (String segment : pkg.split("\\.")) {
      if (TEST_PACKAGE_SEGMENTS.contains(segment)) {
        return true;
      }
    }
    String rest = fqn.substring(pkg.isEmpty() ? 0 : pkg.length() + 1);
    for (String segment : rest.split("[$.]")) {
      if (!segment.isEmpty() && Character.isUpperCase(segment.charAt(0)) && isTestName(segment)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isTestName(String name) {
    if (name.endsWith("Test") || name.endsWith("Tests") || name.endsWith("IT") || name.endsWith("TestCase")) {
      return true;
    }
    if (name.startsWith("Test") && (name.length() == 4 || Character.isUpperCase(name.charAt(4)))) {
      return true;
    }
    for (String prefix : List.of("Stub", "Mock", "Fake")) {
      if (name.startsWith(prefix)
          && name.length() > prefix.length()
          && Character.isUpperCase(name.charAt(prefix.length()))) {
        return true;
      }
    }
    return false;
  }

  /** A concrete class of near-trivial methods that calls almost nothing outside itself (a DTO/bean). */
  private static boolean isDataClass(JsonNode cm) {
    double wmc = num(cm, "wmc");
    if (!"CONCRETE".equals(cm.path("abstractness").asText()) || wmc <= 0) {
      return false;
    }
    Double wmcCc = numOrNull(cm, "wmc_cc");
    if (wmcCc != null && wmcCc / wmc > DATA_CLASS_MAX_MEAN_COMPLEXITY) {
      return false;
    }
    return num(cm, "rfc") <= DATA_CLASS_RFC_PER_WMC * wmc;
  }

  /** Value at or above the population threshold, and above zero (a zero threshold must not match zeros). */
  private static boolean atLeast(double value, Population population, double p) {
    return value > 0 && value >= population.threshold(p);
  }

  /** Last segment of the repository path in report.json or audit.json; the directory name otherwise. */
  private static String repoName(Path auditDir, JsonNode audit) throws IOException {
    JsonNode report = Files.isRegularFile(auditDir.resolve("report.json"))
        ? JSON.readTree(auditDir.resolve("report.json").toFile())
        : null;
    for (JsonNode source : new JsonNode[] {report, audit}) {
      String path = source == null ? "" : source.path("repoPath").asText("");
      String[] parts = path.split("[/\\\\]");
      for (int i = parts.length - 1; i >= 0; i--) {
        if (!parts[i].isBlank()) {
          return parts[i];
        }
      }
    }
    return auditDir.toAbsolutePath().normalize().getFileName().toString();
  }

  static String simpleName(String fqn) {
    return fqn.substring(fqn.lastIndexOf('.') + 1);
  }

  /** Package of a class: its leading lowercase segments (so a nested class maps to its top-level package). */
  static String packageOf(String fqn) {
    String[] parts = fqn.split("\\.");
    StringBuilder pkg = new StringBuilder();
    for (int i = 0; i < parts.length - 1 && !parts[i].isEmpty() && Character.isLowerCase(parts[i].charAt(0)); i++) {
      if (pkg.length() > 0) {
        pkg.append('.');
      }
      pkg.append(parts[i]);
    }
    return pkg.toString();
  }

  private static Map<String, JsonNode> byKey(JsonNode rows, String key) {
    Map<String, JsonNode> out = new LinkedHashMap<>();
    for (JsonNode row : rows) {
      String fqn = row.path(key).asText("");
      if (!fqn.isEmpty() && !isExcluded(fqn)) {
        out.putIfAbsent(fqn, row);
      }
    }
    return out;
  }

  /** Incoming structural edges per class: {total, fromOtherPackage}. Test clients are not counted. */
  private static Map<String, int[]> dependents(Path graph) throws IOException {
    Map<String, int[]> out = new HashMap<>();
    for (String line : Files.readAllLines(graph)) {
      if (line.isBlank()) {
        continue;
      }
      JsonNode edge = JSON.readTree(line);
      if (edge.has("uses") && !edge.path("uses").asBoolean()) {
        continue;
      }
      String client = edge.path("client").asText("");
      String server = edge.path("server").asText("");
      if (client.isEmpty() || server.isEmpty() || client.equals(server) || isExcluded(client)) {
        continue;
      }
      int[] counts = out.computeIfAbsent(server, k -> new int[2]);
      counts[0]++;
      if (!packageOf(client).equals(packageOf(server))) {
        counts[1]++;
      }
    }
    return out;
  }

  private static List<Double> values(Collection<JsonNode> rows, String key) {
    List<Double> out = new ArrayList<>(rows.size());
    for (JsonNode row : rows) {
      out.add(num(row, key));
    }
    return out;
  }

  private static double num(JsonNode node, String key) {
    Double v = numOrNull(node, key);
    return v == null ? 0.0 : v;
  }

  private static Double numOrNull(JsonNode node, String key) {
    if (node == null) {
      return null;
    }
    JsonNode v = node.get(key);
    return v != null && v.isNumber() ? v.asDouble() : null;
  }

  private static List<String> texts(JsonNode array) {
    List<String> out = new ArrayList<>();
    for (JsonNode t : array) {
      out.add(t.asText());
    }
    return out;
  }
}
