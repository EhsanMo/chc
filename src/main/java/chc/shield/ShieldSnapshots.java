package chc.shield;

import chc.patterns.PatternDetector;
import chc.patterns.PatternInstance;
import chc.patterns.PatternType;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.util.io.DisabledOutputStream;

/**
 * Snapshots → detector → chain table, plus structural
 * rename counting between consecutive snapshots. Writes three TSVs per system and opens no
 * outcome: nothing here reads a commit diff for changed names, reach, or any propagation number.
 */
public final class ShieldSnapshots {

  private static final List<PatternType> TYPES =
      List.of(
          PatternType.ADAPTER, PatternType.BRIDGE, PatternType.FACADE, PatternType.FLYWEIGHT);

  private final int minFiles;
  private final Path work;

  public ShieldSnapshots(int minFiles, Path work) {
    this.minFiles = minFiles;
    this.work = work;
  }

  public void run(String system, Path repoPath, String headSha, Path outDir)
      throws IOException {
    Files.createDirectories(outDir);
    List<SnapshotPlanner.Snapshot> plan = new SnapshotPlanner(minFiles).plan(repoPath, headSha);
    try (Repository repo = new FileRepositoryBuilder().findGitDir(repoPath.toFile()).build();
        PrintWriter snaps = writer(outDir.resolve(system + ".snapshots.tsv"));
        PrintWriter chainsOut = writer(outDir.resolve(system + ".chains.tsv"));
        PrintWriter renamesOut = writer(outDir.resolve(system + ".renames.tsv"));
        PrintWriter holdersOut = writer(outDir.resolve(system + ".roleholders.tsv"))) {
      snaps.println(
          "system\tidx\tkind\tyear\tsha\tcommit_time\tjava_files\tfiles_parsed\tparsed_instances\t"
              + "adapter_chains\tbridge_chains\tfacade_chains\tflyweight_chains\tdetect_ms");
      chainsOut.println(
          "system\tidx\tyear\tsha\ttype\tintermediary\tinner\tintermediary_path\tinner_path\t"
              + "main_code\texternal_only");
      renamesOut.println(
          "system\tfrom_idx\tto_idx\ttype\tintermediary\tinner\tside\told_i_path\tnew_i_path\t"
              + "old_s_path\tnew_s_path\tsuccessor");
      holdersOut.println("system\tidx\tclass\ttypes");

      List<Chain> previous = null;
      Map<String, String> previousRenames = Map.of();
      for (int idx = 0; idx < plan.size(); idx++) {
        SnapshotPlanner.Snapshot s = plan.get(idx);
        Path dir = Files.createTempDirectory(work, "shield-" + system + "-");
        try {
          SnapshotExporter.export(repo, s.sha(), dir);
          long t0 = System.nanoTime();
          PatternDetector.Detection detection = new PatternDetector().detectWithContext(dir);
          long ms = (System.nanoTime() - t0) / 1_000_000;
          List<Chain> chains =
              ChainExtractor.extract(detection, ChainExtractor.topLevelPaths(dir));
          Map<PatternType, Integer> counts = ChainExtractor.countByType(chains);
          snaps.printf(
              "%s\t%d\t%s\t%d\t%s\t%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d%n",
              system, idx, s.kind(), s.year(), s.sha(), s.commitTime(), s.javaFiles(),
              detection.filesParsed(), detection.instances().size(),
              counts.getOrDefault(PatternType.ADAPTER, 0),
              counts.getOrDefault(PatternType.BRIDGE, 0),
              counts.getOrDefault(PatternType.FACADE, 0),
              counts.getOrDefault(PatternType.FLYWEIGHT, 0), ms);
          for (Chain c : chains) {
            chainsOut.printf(
                "%s\t%d\t%d\t%s\t%s\t%s\t%s\t%s\t%s\t%b\t%b%n",
                system, idx, s.year(), s.sha(), c.type(), c.intermediary(), c.inner(),
                c.intermediaryPath(), c.innerPath(), c.mainCode(), c.externalOnly());
          }
          writeRoleHolders(holdersOut, system, idx, detection.instances());
          if (previous != null) {
            Map<String, String> renames =
                renamedProductionPaths(repo, plan.get(idx - 1).sha(), s.sha());
            Set<String> now = chains.stream().map(Chain::key).collect(Collectors.toSet());
            Set<String> nowPaths =
                chains.stream()
                    .map(c -> c.type() + "|" + c.intermediaryPath() + "|" + c.innerPath())
                    .collect(Collectors.toSet());
            for (Chain c : previous) {
              if (now.contains(c.key())) {
                continue;
              }
              boolean i = renames.containsKey(c.intermediaryPath());
              boolean in = renames.containsKey(c.innerPath());
              if (i || in) {
                String side = i && in ? "both" : i ? "intermediary" : "inner";
                String newI = renames.getOrDefault(c.intermediaryPath(), c.intermediaryPath());
                String newS = renames.getOrDefault(c.innerPath(), c.innerPath());
                boolean successor = nowPaths.contains(c.type() + "|" + newI + "|" + newS);
                renamesOut.printf(
                    "%s\t%d\t%d\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%b%n",
                    system, idx - 1, idx, c.type(), c.intermediary(), c.inner(), side,
                    c.intermediaryPath(), newI, c.innerPath(), newS, successor);
              }
            }
          }
          previous = chains;
        } finally {
          deleteTree(dir);
        }
      }
    }
  }

  /** Every class holding a role in any of the ten pattern types, with the types it holds. */
  private static void writeRoleHolders(
      PrintWriter out, String system, int idx, List<PatternInstance> instances) {
    Map<String, java.util.TreeSet<String>> byClass = new java.util.TreeMap<>();
    for (PatternInstance inst : instances) {
      for (Set<String> fqns : inst.roles().values()) {
        for (String fqn : fqns) {
          byClass.computeIfAbsent(fqn, k -> new java.util.TreeSet<>()).add(inst.type().name());
        }
      }
    }
    byClass.forEach((fqn, types) -> out.printf("%s\t%d\t%s\t%s%n", system, idx, fqn, String.join(",", types)));
  }

  /** Old path → new path for production {@code .java} files JGit calls RENAME between two commits. */
  private static Map<String, String> renamedProductionPaths(
      Repository repo, String fromSha, String toSha) throws IOException {
    Map<String, String> out = new HashMap<>();
    try (RevWalk walk = new RevWalk(repo);
        DiffFormatter df = new DiffFormatter(DisabledOutputStream.INSTANCE)) {
      df.setRepository(repo);
      df.setDetectRenames(true);
      // JGit's default limit (400 added/deleted paths) silently skips inexact rename detection on a
      // yearly tree diff of any real project, which would undercount renames.
      df.getRenameDetector().setRenameLimit(Integer.MAX_VALUE);
      var a = walk.parseCommit(ObjectId.fromString(fromSha)).getTree();
      var b = walk.parseCommit(ObjectId.fromString(toSha)).getTree();
      for (DiffEntry e : df.scan(a, b)) {
        if (e.getChangeType() == DiffEntry.ChangeType.RENAME
            && e.getOldPath().endsWith(".java")
            && !PatternDetector.isNonProductionSource(Path.of(e.getOldPath()))
            && !PatternDetector.isNonProductionSource(Path.of(e.getNewPath()))) {
          out.put(e.getOldPath(), e.getNewPath());
        }
      }
    }
    return out;
  }

  private static PrintWriter writer(Path p) throws IOException {
    return new PrintWriter(Files.newBufferedWriter(p, StandardCharsets.UTF_8));
  }

  private static void deleteTree(Path dir) throws IOException {
    try (Stream<Path> w = Files.walk(dir)) {
      for (Path p : w.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }
}
