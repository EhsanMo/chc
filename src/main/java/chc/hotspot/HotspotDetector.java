package chc.hotspot;

import chc.history.Transaction;
import chc.structure.PairKey;
import chc.structure.PairMetrics;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Mo et al. (WICSA'15): five architecture-smell "hotspot" flags built on the co-change
 * graph — an unordered edge between two classes exists once their same-commit co-occurrence
 * count (the same measure as {@link chc.propagation.CoOccurrenceCalculator#support}) meets
 * {@code cochangeThreshold} (the catalogue's {@code cochange_thr=4}) — read alongside the
 * structural {@code uses()} edges {@link PairMetrics} already computes.
 *
 * <p><b>Documented interpretation, not a verified reproduction</b> of Mo et al.'s formal
 * definitions: the catalogue names the five patterns and the threshold but does not reproduce
 * their graph-theoretic formalization, and this project has had no independent way to verify
 * it during implementation. Each flag below is a good-faith structural/co-change proxy
 * grounded in the pattern's name and the machinery already built elsewhere in this project —
 * the same honesty-over-fabrication precedent as {@code CBO'}, {@code DLRE_s}/{@code PDS}, and
 * Edge-birth detection:
 *
 * <ul>
 *   <li><b>Unstable Interface</b> — a server class with 2+ distinct structural dependents that
 *       also co-change with it above threshold: an abstraction meant to be a stable interface,
 *       but whose dependents must repeatedly change alongside it anyway.
 *   <li><b>Modularity Violation</b> — two classes in the <em>same</em> containing package that
 *       co-change above threshold with no structural edge in either direction: an undeclared
 *       coupling the structural graph misses entirely.
 *   <li><b>Crossing</b> — the same undeclared-coupling shape as Modularity Violation, but
 *       between <em>different</em> containing packages: it additionally crosses an intended
 *       module boundary. Every qualifying undeclared co-change pair is reported as exactly one
 *       of these two flags, never both.
 *   <li><b>Clique</b> — a maximal set of 3+ classes that all pairwise co-change above
 *       threshold, found via exact Bron–Kerbosch (no fabrication risk: this part is textbook
 *       graph theory, not a literature-fidelity guess).
 *   <li><b>Package Cycle</b> — a directed cycle among containing packages in the structural
 *       graph, restricted to structural edges whose underlying class pair also co-changes
 *       above threshold — a structural dependency cycle reinforced by co-change evidence.
 * </ul>
 *
 * <p>Co-change counts are computed with one pass over {@code survivors} per transaction (all
 * pairs of entities touched in the same commit), not one {@code support()} call per class pair
 * — the latter would be quadratic in class count on top of the linear scan each call already
 * does. Reported not scored, same status as every other unscored metric awaiting
 * the scorecard.
 */
public final class HotspotDetector {

  public static final int DEFAULT_COCHANGE_THRESHOLD = 4;

  public List<HotspotFinding> detect(
      List<PairMetrics> structuralPairs, List<Transaction> survivors, int cochangeThreshold) {
    Map<UnorderedPair, Integer> coChangeCount = countCoChanges(survivors);
    Map<String, Set<String>> coChangeNeighbors =
        neighborsAtOrAbove(coChangeCount, cochangeThreshold);
    Set<PairKey> structuralEdges = structuralEdges(structuralPairs);

    List<HotspotFinding> findings = new ArrayList<>();
    findings.addAll(
        unstableInterfaces(structuralEdges, coChangeCount, cochangeThreshold));
    findings.addAll(undeclaredCoChanges(structuralEdges, coChangeCount, cochangeThreshold));
    findings.addAll(cliques(coChangeNeighbors));
    findings.addAll(packageCycles(structuralEdges, coChangeCount, cochangeThreshold));
    return findings;
  }

  /** Same-commit co-occurrence count per unordered entity pair; reused by {@link HotspotDigest}. */
  static Map<UnorderedPair, Integer> countCoChanges(List<Transaction> survivors) {
    Map<UnorderedPair, Integer> counts = new HashMap<>();
    for (Transaction transaction : survivors) {
      List<String> entities = new ArrayList<>(transaction.entities());
      for (int i = 0; i < entities.size(); i++) {
        for (int j = i + 1; j < entities.size(); j++) {
          UnorderedPair pair = new UnorderedPair(entities.get(i), entities.get(j));
          counts.merge(pair, 1, Integer::sum);
        }
      }
    }
    return counts;
  }

  private static Map<String, Set<String>> neighborsAtOrAbove(
      Map<UnorderedPair, Integer> coChangeCount, int threshold) {
    Map<String, Set<String>> neighbors = new LinkedHashMap<>();
    for (Map.Entry<UnorderedPair, Integer> entry : coChangeCount.entrySet()) {
      if (entry.getValue() < threshold) {
        continue;
      }
      UnorderedPair pair = entry.getKey();
      neighbors.computeIfAbsent(pair.a(), k -> new LinkedHashSet<>()).add(pair.b());
      neighbors.computeIfAbsent(pair.b(), k -> new LinkedHashSet<>()).add(pair.a());
    }
    return neighbors;
  }

  private static Set<PairKey> structuralEdges(List<PairMetrics> structuralPairs) {
    Set<PairKey> edges = new LinkedHashSet<>();
    for (PairMetrics pair : structuralPairs) {
      if (pair.uses()) {
        edges.add(pair.key());
      }
    }
    return edges;
  }

  private static List<HotspotFinding> unstableInterfaces(
      Set<PairKey> structuralEdges, Map<UnorderedPair, Integer> coChangeCount, int threshold) {
    Map<String, Set<String>> reactingDependents = new LinkedHashMap<>();
    for (PairKey edge : structuralEdges) {
      Integer support = coChangeCount.get(new UnorderedPair(edge.client(), edge.server()));
      if (support != null && support >= threshold) {
        reactingDependents
            .computeIfAbsent(edge.server(), k -> new LinkedHashSet<>())
            .add(edge.client());
      }
    }
    List<HotspotFinding> findings = new ArrayList<>();
    for (Map.Entry<String, Set<String>> entry : reactingDependents.entrySet()) {
      if (entry.getValue().size() >= 2) {
        Set<String> members = new LinkedHashSet<>(entry.getValue());
        members.add(entry.getKey());
        findings.add(new HotspotFinding(HotspotType.UNSTABLE_INTERFACE, members));
      }
    }
    return findings;
  }

  private static List<HotspotFinding> undeclaredCoChanges(
      Set<PairKey> structuralEdges, Map<UnorderedPair, Integer> coChangeCount, int threshold) {
    List<HotspotFinding> findings = new ArrayList<>();
    for (Map.Entry<UnorderedPair, Integer> entry : coChangeCount.entrySet()) {
      if (entry.getValue() < threshold) {
        continue;
      }
      UnorderedPair pair = entry.getKey();
      boolean structurallyLinked =
          structuralEdges.contains(new PairKey(pair.a(), pair.b()))
              || structuralEdges.contains(new PairKey(pair.b(), pair.a()));
      if (structurallyLinked) {
        continue;
      }
      HotspotType type =
          containingPackage(pair.a()).equals(containingPackage(pair.b()))
              ? HotspotType.MODULARITY_VIOLATION
              : HotspotType.CROSSING;
      findings.add(new HotspotFinding(type, Set.of(pair.a(), pair.b())));
    }
    return findings;
  }

  private static List<HotspotFinding> cliques(Map<String, Set<String>> neighbors) {
    List<Set<String>> maximalCliques = new ArrayList<>();
    bronKerbosch(
        new LinkedHashSet<>(),
        new LinkedHashSet<>(neighbors.keySet()),
        new LinkedHashSet<>(),
        neighbors,
        maximalCliques);
    List<HotspotFinding> findings = new ArrayList<>();
    for (Set<String> clique : maximalCliques) {
      if (clique.size() >= 3) {
        findings.add(new HotspotFinding(HotspotType.CLIQUE, clique));
      }
    }
    return findings;
  }

  /** Textbook Bron–Kerbosch (no pivoting) — exact enumeration of all maximal cliques. */
  private static void bronKerbosch(
      Set<String> r,
      Set<String> p,
      Set<String> x,
      Map<String, Set<String>> neighbors,
      List<Set<String>> out) {
    if (p.isEmpty() && x.isEmpty()) {
      if (!r.isEmpty()) {
        out.add(new LinkedHashSet<>(r));
      }
      return;
    }
    for (String v : new ArrayList<>(p)) {
      Set<String> neighborsOfV = neighbors.getOrDefault(v, Set.of());
      Set<String> rNext = new LinkedHashSet<>(r);
      rNext.add(v);
      Set<String> pNext = new LinkedHashSet<>(p);
      pNext.retainAll(neighborsOfV);
      Set<String> xNext = new LinkedHashSet<>(x);
      xNext.retainAll(neighborsOfV);
      bronKerbosch(rNext, pNext, xNext, neighbors, out);
      p.remove(v);
      x.add(v);
    }
  }

  private static List<HotspotFinding> packageCycles(
      Set<PairKey> structuralEdges, Map<UnorderedPair, Integer> coChangeCount, int threshold) {
    Map<String, Set<String>> packageGraph = new LinkedHashMap<>();
    for (PairKey edge : structuralEdges) {
      Integer support = coChangeCount.get(new UnorderedPair(edge.client(), edge.server()));
      if (support == null || support < threshold) {
        continue;
      }
      String from = containingPackage(edge.client());
      String to = containingPackage(edge.server());
      if (from.equals(to)) {
        continue;
      }
      packageGraph.computeIfAbsent(from, k -> new LinkedHashSet<>()).add(to);
    }

    List<HotspotFinding> findings = new ArrayList<>();
    Set<String> globalVisited = new LinkedHashSet<>();
    Set<Set<String>> reported = new LinkedHashSet<>();
    for (String start : packageGraph.keySet()) {
      if (!globalVisited.contains(start)) {
        findCycles(
            start,
            packageGraph,
            globalVisited,
            new ArrayDeque<>(),
            new LinkedHashSet<>(),
            findings,
            reported);
      }
    }
    return findings;
  }

  /** DFS cycle detection reporting each distinct cycle's member set once. */
  private static void findCycles(
      String node,
      Map<String, Set<String>> graph,
      Set<String> globalVisited,
      Deque<String> path,
      Set<String> onPath,
      List<HotspotFinding> findings,
      Set<Set<String>> reported) {
    path.addLast(node);
    onPath.add(node);
    for (String next : graph.getOrDefault(node, Set.of())) {
      if (onPath.contains(next)) {
        List<String> cycle = new ArrayList<>();
        boolean started = false;
        for (String p : path) {
          if (p.equals(next)) {
            started = true;
          }
          if (started) {
            cycle.add(p);
          }
        }
        Set<String> members = new LinkedHashSet<>(cycle);
        if (members.size() >= 2 && reported.add(members)) {
          findings.add(new HotspotFinding(HotspotType.PACKAGE_CYCLE, members));
        }
      } else if (!globalVisited.contains(next)) {
        findCycles(next, graph, globalVisited, path, onPath, findings, reported);
      }
    }
    path.removeLast();
    onPath.remove(node);
    globalVisited.add(node);
  }

  private static String containingPackage(String fqn) {
    int lastDot = fqn.lastIndexOf('.');
    return lastDot < 0 ? "" : fqn.substring(0, lastDot);
  }

  record UnorderedPair(String a, String b) {
    UnorderedPair {
      if (a.compareTo(b) > 0) {
        String tmp = a;
        a = b;
        b = tmp;
      }
    }
  }
}
