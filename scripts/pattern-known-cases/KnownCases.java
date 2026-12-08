import chc.patterns.*;
import java.nio.file.*;
import java.util.*;

/**
 * Runs PatternDetector on corpus projects and checks known real pattern instances. Each row of
 * the cases file: id, project dir, polarity (+ must be reported, - must not), type, roles
 * ({@code ROLE=fqn,fqn;ROLE=fqn}, a subset match), note. A failing row prints the instances
 * that mention its first class.
 */
public class KnownCases {
  public static void main(String[] a) throws Exception {
    Path corpus = Path.of(a[0]);
    Map<String, List<PatternInstance>> cache = new HashMap<>();
    int hit = 0, total = 0;
    for (String line : Files.readAllLines(Path.of(a[1]))) {
      if (line.isBlank() || line.startsWith("#")) continue;
      String[] f = line.split("\t");
      String id = f[0], project = f[1], polarity = f[2];
      PatternType type = PatternType.valueOf(f[3]);
      Map<PatternRole, Set<String>> want = new LinkedHashMap<>();
      for (String r : f[4].split(";")) {
        String[] kv = r.split("=");
        want.put(PatternRole.valueOf(kv[0]), new LinkedHashSet<>(Arrays.asList(kv[1].split(","))));
      }
      List<PatternInstance> found = cache.computeIfAbsent(project, p -> {
        try { long t = System.nanoTime(); var r = new PatternDetector().detect(corpus.resolve(p));
          System.err.printf("[%s detected %d instances in %.1fs]%n", p, r.size(), (System.nanoTime()-t)/1e9); return r; }
        catch (Exception e) { throw new RuntimeException(e); }
      });
      boolean match = found.stream().anyMatch(i -> i.type() == type
          && want.entrySet().stream().allMatch(e -> i.classesFor(e.getKey()).containsAll(e.getValue())));
      boolean ok = polarity.equals("+") == match;
      total++; if (ok) hit++;
      System.out.printf("%s %-5s %s %-15s %s%n", ok ? "PASS" : "FAIL", id, polarity, type, f.length > 5 ? f[5] : "");
      if (!ok) {
        String key = want.values().iterator().next().iterator().next();
        found.stream().filter(i -> i.roles().values().stream().anyMatch(s -> s.contains(key)))
            .forEach(i -> System.out.println("        seen: " + i.type() + " " + i.roles()));
      }
    }
    System.out.printf("%d/%d as expected%n", hit, total);
  }
}
