package chc.replay;

import chc.changes.AtomicChangeDiffer;
import chc.exittest.GitTreeSnapshot;
import chc.explain.RepoReader;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import chc.idc.IdcCalculator;
import chc.idc.IdcScore;
import chc.idc.Kappa;
import chc.idc.VolatilityTable;
import chc.propagation.CoOccurrenceCalculator;
import chc.structure.PairMetrics;
import chc.structure.StructuralGraphBuilder;
import chc.validate.TemporalSplit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import org.eclipse.jgit.api.errors.GitAPIException;

public final class HistoricalReplay {

  public static final List<String> OUTPUT_FILES =
      List.of("replay.json", "replay-summary.tsv", "replay.md");

  static final List<String> RANKERS = List.of("support", "confidence", "current", "random");
  private static final long RANDOM_SEED = 13L;
  private static final int GRAPH_CACHE_SIZE = 4;

  record Rating(String candidate, int support, Double confidence, Double currentScore) {}

  record RankedCandidate(String candidate, Double score, boolean hit, FollowUpVerifier.Evidence evidence) {}

  record SeedResult(
      String sha, String parentSha, SeedEdit seed, int candidateCount,
      Map<String, List<RankedCandidate>> rankings, Map<String, FollowUpVerifier.Evidence> verifiedFollowUps) {}

  private final Path root;
  private final int k;
  private final Random randomOrder = new Random(RANDOM_SEED);
  private final List<Transaction> history;
  private final Map<String, Map<String, int[]>> tallies = new HashMap<>();
  private final Map<String, List<PairMetrics>> parentGraphs = new LinkedHashMap<>(8, 0.75f, true) {
    @Override
    protected boolean removeEldestEntry(Map.Entry<String, List<PairMetrics>> eldest) {
      return size() > GRAPH_CACHE_SIZE;
    }
  };

  private HistoricalReplay(Path root, int k, List<Transaction> history) {
    this.root = root;
    this.k = k;
    this.history = history;
  }

  public static void run(Path root, Path out, int maxSeeds, int k, double cut)
      throws IOException, GitAPIException {
    if (!(cut > 0 && cut < 1)) {
      throw new IllegalArgumentException("--cut must be in (0, 1)");
    }
    List<Transaction> transactions = new ArrayList<>(new HistoryExtractor().extract(root));
    // HistoryExtractor preserves the newest-first walk within timestamp ties. Reversing
    // before the stable time sort visits parents before their same-second children.
    Collections.reverse(transactions);
    TemporalSplit split = TemporalSplit.at(transactions, cut);
    List<Transaction> history = new ArrayList<>(split.train());
    history.addAll(split.test());
    HistoricalReplay replay = new HistoricalReplay(root, k, history);
    List<SeedResult> results = replay.evaluate(split.train().size(), maxSeeds);
    String repoName = root.toAbsolutePath().normalize().getFileName().toString();
    ReplayReport.write(out, repoName, k, maxSeeds, split, results);
  }

  private List<SeedResult> evaluate(int firstTest, int maxSeeds) throws IOException {
    List<SeedResult> results = new ArrayList<>();
    try (RepoReader repo = new RepoReader(root)) {
      FollowUpVerifier verifier = new FollowUpVerifier(repo);
      for (int index = firstTest; index < history.size() && results.size() < maxSeeds; index++) {
        Transaction commit = history.get(index);
        if (commit.parentCount() != 1 || commit.changedFiles().isEmpty()) {
          continue;
        }
        var snapshots = AtomicChangeDiffer.snapshotsFor(root, commit);
        tallies.put(commit.sha(), VolatilityTable.tallyOf(commit, snapshots));
        SeedEdit seed = SeedEdit.firstIn(snapshots);
        if (seed == null) {
          continue;
        }

        String parent = repo.parentOf(commit.sha());
        List<PairMetrics> pairs = parentGraph(parent);
        List<PairMetrics> candidates = pairs.stream()
            .filter(p -> p.key().server().equals(seed.type()))
            .sorted(Comparator.comparing(p -> p.key().client()))
            .toList();
        List<Rating> ratings = candidates.isEmpty() ? List.of()
            : rate(seed.type(), pairs, candidates, priorHistory(repo, parent, index));
        Map<String, List<Rating>> orders = rank(ratings);
        Set<String> names = ratings.stream().map(Rating::candidate).collect(Collectors.toSet());
        Map<String, FollowUpVerifier.Evidence> evidence =
            new TreeMap<>(verifier.verify(history, index, seed, names));
        results.add(new SeedResult(commit.sha(), parent, seed, candidates.size(),
            attachEvidence(orders, evidence), evidence));
      }
    }
    return results;
  }

  private List<PairMetrics> parentGraph(String parent) throws IOException {
    List<PairMetrics> cached = parentGraphs.get(parent);
    if (cached != null) {
      return cached;
    }
    Path snapshot = Files.createTempDirectory("chc-replay-parent-");
    try {
      GitTreeSnapshot.writeJavaFiles(root, parent, snapshot);
      List<PairMetrics> pairs = new StructuralGraphBuilder().buildForReplay(snapshot);
      parentGraphs.put(parent, pairs);
      return pairs;
    } finally {
      GitTreeSnapshot.cleanUp(snapshot, "replay parent");
    }
  }

  private List<Transaction> priorHistory(RepoReader repo, String parent, int seedIndex)
      throws IOException {
    Set<String> ancestors = repo.ancestorsOf(parent);
    return history.subList(0, seedIndex).stream()
        .filter(t -> t.commitTime().isBefore(history.get(seedIndex).commitTime()))
        .filter(t -> ancestors.contains(t.sha()))
        .filter(t -> !t.entities().isEmpty())
        .toList();
  }

  private List<Rating> rate(
      String seedType, List<PairMetrics> graph, List<PairMetrics> candidates,
      List<Transaction> prior) throws IOException {
    Map<String, VolatilityTable.Counts> counts = new HashMap<>();
    for (Transaction transaction : prior) {
      Map<String, int[]> tally = tallies.get(transaction.sha());
      if (tally == null) {
        tally = VolatilityTable.tallyOf(transaction, AtomicChangeDiffer.snapshotsFor(root, transaction));
        tallies.put(transaction.sha(), tally);
      }
      tally.forEach((fqn, t) -> counts.merge(fqn, new VolatilityTable.Counts(t[0], t[1]),
          (a, b) -> new VolatilityTable.Counts(
              a.interfaceChanging() + b.interfaceChanging(), a.touching() + b.touching())));
    }
    VolatilityTable volatility = VolatilityTable.fromCounts(counts);
    Map<String, Double> netByClient = new HashMap<>();
    for (IdcScore score : new IdcCalculator(Kappa.DEFAULT).computeFromPairs(graph, volatility)) {
      netByClient.put(score.clientFqn(), score.net());
    }
    List<Transaction> seedTransactions = prior.stream()
        .filter(t -> t.entities().contains(seedType)).toList();
    CoOccurrenceCalculator cochange = new CoOccurrenceCalculator();
    List<Rating> ratings = new ArrayList<>(candidates.size());
    for (PairMetrics pair : candidates) {
      String client = pair.key().client();
      int support = cochange.support(seedTransactions, client, seedType);
      Double confidence = cochange.confidence(support, seedTransactions.size());
      // Same composite as the audit scorecard's idcNetXCocc row.
      double current = netByClient.getOrDefault(client, 0.0) * pair.cocc();
      ratings.add(new Rating(client, support, confidence, Double.isFinite(current) ? current : null));
    }
    return ratings;
  }

  private Map<String, List<Rating>> rank(List<Rating> ratings) {
    Map<String, List<Rating>> orders = new LinkedHashMap<>();
    orders.put("support", top(ratings, Rating::support));
    orders.put("confidence", top(ratings, r -> sortable(r.confidence())));
    orders.put("current", top(ratings, r -> sortable(r.currentScore())));
    List<Rating> random = new ArrayList<>(ratings);
    Collections.shuffle(random, randomOrder);
    orders.put("random", random.subList(0, Math.min(k, random.size())));
    return orders;
  }

  private List<Rating> top(List<Rating> ratings, ToDoubleFunction<Rating> metric) {
    return ratings.stream().sorted(Comparator.comparingDouble(metric).reversed()
        .thenComparing(Rating::candidate)).limit(k).toList();
  }

  private static double sortable(Double score) {
    return score == null ? Double.NEGATIVE_INFINITY : score;
  }

  private static Map<String, List<RankedCandidate>> attachEvidence(
      Map<String, List<Rating>> orders, Map<String, FollowUpVerifier.Evidence> hits) {
    Map<String, List<RankedCandidate>> rankings = new LinkedHashMap<>();
    orders.forEach((name, results) -> rankings.put(name, results.stream().map(result -> {
      Double score = switch (name) {
        case "support" -> (double) result.support();
        case "confidence" -> result.confidence();
        case "current" -> result.currentScore();
        default -> null;
      };
      var evidence = hits.get(result.candidate());
      return new RankedCandidate(result.candidate(), score, evidence != null, evidence);
    }).toList()));
    return rankings;
  }
}
