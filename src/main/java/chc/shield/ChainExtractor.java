package chc.shield;

import chc.patterns.PatternDetector;
import chc.patterns.PatternInstance;
import chc.patterns.PatternRole;
import chc.patterns.PatternType;
import chc.structure.PackageNameReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Chain split: ADAPTER → one chain per adaptee; BRIDGE → (ABSTRACTION,
 * IMPLEMENTOR); FACADE → one per subsystem; FLYWEIGHT → one per concrete flyweight. Structure
 * only; no history is read.
 */
public final class ChainExtractor {

  private static final String MAIN = "src/main/java/";

  private ChainExtractor() {}

  private static final java.util.regex.Pattern TOP_LEVEL_TYPE =
      java.util.regex.Pattern.compile(
          "(?m)^(?:(?:public|protected|private|abstract|final|static|sealed|non-sealed|strictfp)\\s+)*"
              + "(?:class|interface|enum|record|@interface)\\s+([A-Za-z_$][A-Za-z0-9_$]*)");

  /**
   * FQN → repo-relative path for every top-level type, found by package declaration plus a
   * column-0 type declaration (a file may declare several, as caffeine's {@code Interner.java}
   * does). When two files declare one FQN (guava's {@code android/} copy), the one under {@code
   * src/main/java/} wins, then the alphabetically first.
   */
  static Map<String, String> topLevelPaths(Path root) throws IOException {
    Map<String, String> byFqn = new LinkedHashMap<>();
    try (Stream<Path> walk = Files.walk(root)) {
      for (Path p : walk.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))
          .filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
        String pkg = PackageNameReader.read(p);
        String rel = root.relativize(p).toString().replace('\\', '/');
        String fileType = p.getFileName().toString().replaceFirst("\\.java$", "");
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        names.add(fileType);
        var m = TOP_LEVEL_TYPE.matcher(new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8));
        while (m.find()) {
          names.add(m.group(1));
        }
        for (String name : names) {
          String fqn = pkg.isEmpty() ? name : pkg + "." + name;
          byFqn.merge(fqn, rel, (old, neu) -> containsMain(neu) && !containsMain(old) ? neu : old);
        }
      }
    }
    return byFqn;
  }

  static String pathOf(Map<String, String> topLevel, String fqn) {
    String candidate = fqn;
    while (true) {
      String path = topLevel.get(candidate);
      if (path != null) {
        return path;
      }
      int dot = candidate.lastIndexOf('.');
      if (dot < 0) {
        return "";
      }
      candidate = candidate.substring(0, dot);
    }
  }

  public static List<Chain> extract(
      PatternDetector.Detection detection, Map<String, String> topLevel) {
    List<Chain> chains = new ArrayList<>();
    for (PatternInstance inst : detection.instances()) {
      PatternType type = inst.type();
      PatternRole iRole;
      PatternRole sRole;
      switch (type) {
        case ADAPTER -> {
          iRole = PatternRole.ADAPTER;
          sRole = PatternRole.ADAPTEE;
        }
        case BRIDGE -> {
          iRole = PatternRole.ABSTRACTION;
          sRole = PatternRole.IMPLEMENTOR;
        }
        case FACADE -> {
          iRole = PatternRole.FACADE;
          sRole = PatternRole.SUBSYSTEM;
        }
        case FLYWEIGHT -> {
          iRole = PatternRole.FLYWEIGHT_FACTORY;
          sRole = PatternRole.CONCRETE_FLYWEIGHT;
        }
        default -> {
          continue;
        }
      }
      for (String i : new TreeSet<>(inst.classesFor(iRole))) {
        for (String s : new TreeSet<>(inst.classesFor(sRole))) {
          String ip = pathOf(topLevel, i);
          String sp = pathOf(topLevel, s);
          boolean main = containsMain(ip) && containsMain(sp);
          boolean ext =
              type == PatternType.ADAPTER && detection.externalOnlySupertypes().contains(i);
          chains.add(new Chain(type, i, s, ip, sp, main, ext));
        }
      }
    }
    chains.sort(
        Comparator.comparing((Chain c) -> c.type().name())
            .thenComparing(Chain::intermediary)
            .thenComparing(Chain::inner));
    return chains;
  }

  static boolean containsMain(String path) {
    return path.startsWith(MAIN) || path.contains("/" + MAIN);
  }

  /** Chain counts per type, for the inventory. */
  public static Map<PatternType, Integer> countByType(List<Chain> chains) {
    Map<PatternType, Integer> m = new HashMap<>();
    for (Chain c : chains) {
      m.merge(c.type(), 1, Integer::sum);
    }
    return m;
  }
}
