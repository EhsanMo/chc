package chc.patterns;

import chc.score.PairScore;
import chc.structure.PairKey;
import chc.validate.Statistics;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Per (pattern, role): population vs SLOC-matched control, median + IQR, Mann-Whitney U,
 * Cliff's δ, verdict. <b>Not a scoring input</b> — excludes design-pattern participation from
 * every score; this reports an observed association only.
 */
public final class PatternEffectAnalyzer {

  private static final int MIN_GROUP_SIZE = 10;

  /**
   * Compute pattern effects for all detected (pattern, role) pairs where the server holds
   * the role.
   *
   * @param scores  all pair scores from the repo (used for absorption rates + SLOC matching)
   * @param patterns detected pattern instances from the repo
   * @param serverSloc map from server FQN to SLOC count (from class metrics)
   * @return one {@link PatternEffect} per (pattern, role) that has a population
   */
  public List<PatternEffect> analyze(
      List<PairScore> scores,
      List<PatternInstance> patterns,
      Map<String, Integer> serverSloc) {

    // Build reverse index: server FQN → set of (pattern, role) it holds.
    Map<String, List<RoleKey>> serverRoles = buildServerRoleIndex(patterns);

    // Collect population and control absorption rates per (pattern, role).
    Map<RoleKey, List<Double>> popAbsorption = new LinkedHashMap<>();
    Map<RoleKey, List<Double>> ctrlAbsorption = new LinkedHashMap<>();

    for (PairScore score : scores) {
      String server = score.key().server();
      Double absorption = score.headline().absorptionRate();
      if (absorption == null) {
        continue;
      }
      List<RoleKey> roles = serverRoles.getOrDefault(server, List.of());
      Integer sloc = serverSloc.get(server);
      if (sloc == null) {
        continue;
      }
      for (RoleKey rk : roles) {
        popAbsorption.computeIfAbsent(rk, k -> new ArrayList<>()).add(absorption);
      }
      // Control: only if server holds no role in any pattern.
      if (roles.isEmpty()) {
        // Defer control matching — we need all population sets first.
      }
    }

    // Build the set of all servers that hold any role.
    Set<String> roleServers = serverRoles.keySet();

    // Now collect control absorption rates: SLOC-matched (±20%) servers with no role.
    for (Map.Entry<RoleKey, List<Double>> entry : popAbsorption.entrySet()) {
      RoleKey rk = entry.getKey();
      // Compute median SLOC of the population servers for this role.
      List<Double> popSlocs = new ArrayList<>();
      for (PairScore score : scores) {
        String server = score.key().server();
        List<RoleKey> roles = serverRoles.getOrDefault(server, List.of());
        if (roles.contains(rk)) {
          Integer sloc = serverSloc.get(server);
          if (sloc != null) {
            popSlocs.add((double) sloc);
          }
        }
      }
      if (popSlocs.isEmpty()) {
        continue;
      }
      double medianPopSloc = Statistics.median(popSlocs.stream().mapToDouble(d -> d).toArray());
      double lowBound = medianPopSloc * 0.8;
      double highBound = medianPopSloc * 1.2;

      List<Double> controlRates = new ArrayList<>();
      for (PairScore score : scores) {
        String server = score.key().server();
        List<RoleKey> roles = serverRoles.getOrDefault(server, List.of());
        if (!roles.isEmpty()) {
          continue; // skip servers that hold any role
        }
        Integer sloc = serverSloc.get(server);
        if (sloc == null) {
          continue;
        }
        if (sloc >= lowBound && sloc <= highBound) {
          Double absorption = score.headline().absorptionRate();
          if (absorption != null) {
            controlRates.add(absorption);
          }
        }
      }
      ctrlAbsorption.put(rk, controlRates);
    }

    // Build results.
    List<PatternEffect> effects = new ArrayList<>();
    for (RoleKey rk : popAbsorption.keySet()) {
      List<Double> popRates = popAbsorption.get(rk);
      List<Double> ctrlRates = ctrlAbsorption.getOrDefault(rk, List.of());
      int popN = popRates.size();
      int ctrlN = ctrlRates.size();

      if (popN < MIN_GROUP_SIZE || ctrlN < MIN_GROUP_SIZE) {
        effects.add(
            new PatternEffect(
                rk.pattern(),
                rk.role(),
                popN,
                ctrlN,
                null,
                null,
                null,
                null,
                null,
                null,
                "INSUFFICIENT_EVIDENCE"));
        continue;
      }

      double[] popArr = popRates.stream().mapToDouble(d -> d).toArray();
      double[] ctrlArr = ctrlRates.stream().mapToDouble(d -> d).toArray();

      double popMedian = Statistics.median(popArr);
      double popIqr = Statistics.iqr(popArr);
      double ctrlMedian = Statistics.median(ctrlArr);
      double ctrlIqr = Statistics.iqr(ctrlArr);
      double u = Statistics.mannWhitneyU(popArr, ctrlArr);
      double delta = Statistics.cliffsDelta(popArr, ctrlArr);

      String verdict = deriveVerdict(delta);
      effects.add(
          new PatternEffect(
              rk.pattern(),
              rk.role(),
              popN,
              ctrlN,
              popMedian,
              popIqr,
              ctrlMedian,
              ctrlIqr,
              u,
              delta,
              verdict));
    }

    effects.sort(
        Comparator.comparing((PatternEffect e) -> e.pattern())
            .thenComparing(PatternEffect::role));
    return effects;
  }

  private static String deriveVerdict(double delta) {
    double absDelta = Math.abs(delta);
    if (absDelta < 0.147) {
      return "NO_SIGNAL";
    }
    if (absDelta < 0.33) {
      return "SMALL_EFFECT";
    }
    if (absDelta < 0.474) {
      return "MEDIUM_EFFECT";
    }
    return "LARGE_EFFECT";
  }

  private static Map<String, List<RoleKey>> buildServerRoleIndex(List<PatternInstance> patterns) {
    Map<String, List<RoleKey>> index = new LinkedHashMap<>();
    for (PatternInstance instance : patterns) {
      for (Map.Entry<PatternRole, Set<String>> entry : instance.roles().entrySet()) {
        RoleKey rk = new RoleKey(instance.type(), entry.getKey());
        for (String fqn : entry.getValue()) {
          index.computeIfAbsent(fqn, k -> new ArrayList<>()).add(rk);
        }
      }
    }
    return index;
  }

  record RoleKey(PatternType pattern, PatternRole role) {}
}
