package chc.shield;

import chc.patterns.PatternDetector;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.TreeWalk;

/**
 * For each year, the first commit on or after 1 January (UTC, commit time, all
 * commits reachable from the given head, by commit time; ties by SHA, where {@code
 * chc.history.HistoryExtractor} keeps walk order), starting at the first year in which any commit's
 * tree holds at least {@code minFiles} production Java files, plus the head itself. "Production" is {@link PatternDetector}'s own filter, so a
 * snapshot's file count is the number of files the detector will parse.
 */
public final class SnapshotPlanner {

  public static final int DEFAULT_MIN_FILES = 50;

  /** One planned snapshot. {@code kind} is {@code YEAR} or {@code HEAD}. */
  public record Snapshot(String kind, int year, String sha, Instant commitTime, int javaFiles) {}

  private final int minFiles;

  public SnapshotPlanner(int minFiles) {
    this.minFiles = minFiles;
  }

  public List<Snapshot> plan(Path repoPath, String headSha) throws IOException {
    try (Repository repository = new FileRepositoryBuilder().findGitDir(repoPath.toFile()).build();
        RevWalk walk = new RevWalk(repository)) {
      ObjectId head = repository.resolve(headSha);
      if (head == null) {
        throw new IllegalArgumentException("Unknown head sha " + headSha + " in " + repoPath);
      }
      walk.markStart(walk.parseCommit(head));
      List<RevCommit> commits = new ArrayList<>();
      for (RevCommit c : walk) {
        commits.add(c);
      }
      commits.sort(
          Comparator.comparingInt(RevCommit::getCommitTime)
              .thenComparing(c -> c.getId().name()));

      int headYear = yearOf(commits.get(commits.size() - 1));
      int startYear = startYear(repository, commits);
      List<Snapshot> out = new ArrayList<>();
      for (int year = startYear; year <= headYear; year++) {
        long threshold = LocalDate.of(year, 1, 1).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
        RevCommit first = null;
        for (RevCommit c : commits) {
          if (c.getCommitTime() >= threshold) {
            first = c;
            break;
          }
        }
        if (first == null || yearOf(first) != year) {
          continue; // no commit in this calendar year
        }
        out.add(snapshot("YEAR", year, first, productionJavaFiles(repository, first)));
      }
      RevCommit headCommit = walk.parseCommit(head);
      if (out.isEmpty() || !out.get(out.size() - 1).sha().equals(headCommit.getId().name())) {
        out.add(
            snapshot(
                "HEAD", yearOf(headCommit), headCommit, productionJavaFiles(repository, headCommit)));
      }
      return out;
    }
  }

  /**
   * The calendar year of the first commit (in time order) whose tree holds at least {@code
   * minFiles} production Java files: "the first year in which the production tree holds ≥ 50 Java
   * files". Its own Jan-1 snapshot may hold fewer; a system that never reaches it starts, and
   * ends, at the head snapshot ({@code Integer.MAX_VALUE} → the year loop is empty).
   */
  private int startYear(Repository repository, List<RevCommit> commits) throws IOException {
    for (RevCommit c : commits) {
      if (productionJavaFiles(repository, c) >= minFiles) {
        return yearOf(c);
      }
    }
    return Integer.MAX_VALUE;
  }

  private static Snapshot snapshot(String kind, int year, RevCommit c, int files) {
    return new Snapshot(
        kind, year, c.getId().name(), Instant.ofEpochSecond(c.getCommitTime()), files);
  }

  private static int yearOf(RevCommit c) {
    return Instant.ofEpochSecond(c.getCommitTime()).atOffset(ZoneOffset.UTC).getYear();
  }

  static int productionJavaFiles(Repository repository, RevCommit commit) throws IOException {
    int n = 0;
    try (TreeWalk tw = new TreeWalk(repository)) {
      tw.addTree(commit.getTree());
      tw.setRecursive(true);
      while (tw.next()) {
        String path = tw.getPathString();
        if (path.endsWith(".java")
            && !PatternDetector.isNonProductionSource(java.nio.file.Path.of(path))) {
          n++;
        }
      }
    }
    return n;
  }
}
