package chc.score;

import chc.changes.AtomicChange;
import chc.changes.AtomicChangeDiffer;
import chc.changes.TypeHierarchyIndex;
import chc.history.FilterStack;
import chc.history.FilterStackResult;
import chc.history.HistoryExtractor;
import chc.history.Transaction;
import chc.propagation.ChangeClassifier;
import chc.propagation.ChangeOrigin;
import chc.propagation.CoChangeJoiner;
import chc.propagation.CoOccurrenceCalculator;
import chc.propagation.CommitClassification;
import chc.propagation.EdgeBirthFinder;
import chc.propagation.NullModel;
import chc.propagation.Origin;
import chc.propagation.PropagationMatrix;
import chc.propagation.ReactionLagCalculator;
import chc.propagation.ReactionLagStats;
import chc.propagation.RippleChainBuilder;
import chc.structure.PairKey;
import chc.structure.PairMetrics;
import chc.structure.StructuralGraphBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import org.eclipse.jgit.api.errors.GitAPIException;

/**
 * Wires the structural graph, filtered commit history, atomic-change differ, and hidden/exposed
 * classifier + co-change join into one {@link AnalysisReport} per repo.
 *
 * <p><b>Edge-birth gating:</b> each pair is scored only against commits after
 * {@link EdgeBirthFinder}'s edge-birth commit, the earliest historical revision of the client's own
 * file that already references the server. A pair whose edge predates the walked history (no
 * revision found) falls back to its entire filtered history. This is a documented behavior change
 * from the earlier scoring.
 *
 * <p><b>Scoring metrics:</b> ROSE support/confidence, computed edge-agnostically like the change
 * frequency {@code freq}; reaction-lag distribution, computed over the same edge-gated commits as
 * {@code matrices}.
 */
public final class RepoScorer {

  /** Robbes et al.'s median client-reaction-lag finding — the report's single-window summary. */
  public static final Duration HEADLINE_WINDOW = Duration.ofDays(14);

  /** The maximum reaction-lag window: Robbes et al.'s Q3, and {@link CoChangeJoiner}'s widest Δ. */
  private static final Duration MAX_REACTION_WINDOW =
      CoChangeJoiner.DEFAULT_DELTA_WINDOWS.get(CoChangeJoiner.DEFAULT_DELTA_WINDOWS.size() - 1);

  public AnalysisReport analyze(Path root) throws IOException, GitAPIException {
    List<PairMetrics> graphPairs = new StructuralGraphBuilder().build(root);
    // One blob-keyed parse cache for the run: history parses every blob a commit introduced,
    // and the dispatch resolver's whole-tree sides below are assembled from those same facts.
    TypeHierarchyIndex blobIndex = new TypeHierarchyIndex();
    List<Transaction> allTransactions = new HistoryExtractor(blobIndex).extract(root);
    return analyze(root, graphPairs, allTransactions, blobIndex);
  }

  /**
   * Same analysis over a structural graph and history the caller already built (performance:
   * {@code chc audit} shares one graph and one history extraction instead of rebuilding both).
   * {@code graphPairs} is the unfiltered {@link StructuralGraphBuilder#build} result; {@code
   * allTransactions} must come from {@code new HistoryExtractor(blobIndex).extract(root)}.
   */
  public AnalysisReport analyze(
      Path root,
      List<PairMetrics> graphPairs,
      List<Transaction> allTransactions,
      TypeHierarchyIndex blobIndex)
      throws IOException, GitAPIException {
    return analyze(root, graphPairs, allTransactions, blobIndex, null);
  }

  /**
   * {@link #analyze(Path, List, List, TypeHierarchyIndex)} with {@code snapshotObserver} (nullable)
   * handed the before/after snapshots of every transaction the differ parses (the survivors touching
   * a server class, not the whole history).
   */
  public AnalysisReport analyze(
      Path root,
      List<PairMetrics> graphPairs,
      List<Transaction> allTransactions,
      TypeHierarchyIndex blobIndex,
      BiConsumer<Transaction, AtomicChangeDiffer.Snapshots> snapshotObserver)
      throws IOException, GitAPIException {
    List<PairMetrics> pairs = graphPairs.stream().filter(PairMetrics::uses).toList();

    Instant firstCommitTime =
        allTransactions.isEmpty() ? Instant.EPOCH : allTransactions.get(0).commitTime();
    FilterStackResult filterResult = new FilterStack().apply(allTransactions, firstCommitTime);
    List<Transaction> survivors = filterResult.survivors();

    Set<String> serverFqns =
        pairs.stream().map(p -> p.key().server()).collect(Collectors.toSet());

    // Edge-birth commit per pair, found once per distinct client FQN (many pairs share a client)
    // by walking that client's own file history for the oldest revision that already references
    // the server's simple name.
    Map<String, Set<String>> serverSimpleNamesByClientFqn = new LinkedHashMap<>();
    for (PairMetrics pair : pairs) {
      serverSimpleNamesByClientFqn
          .computeIfAbsent(pair.key().client(), k -> new LinkedHashSet<>())
          .add(simpleName(pair.key().server()));
    }
    EdgeBirthFinder edgeBirthFinder = new EdgeBirthFinder();
    Map<String, Map<String, EdgeBirthFinder.Revision>> edgeBirthsByClientFqn =
        edgeBirthFinder.findEdgeBirths(root, allTransactions, serverSimpleNamesByClientFqn);
    Map<PairKey, EdgeBirthFinder.Revision> edgeBirthByPair = new LinkedHashMap<>();
    for (PairMetrics pair : pairs) {
      String serverSimpleName = simpleName(pair.key().server());
      EdgeBirthFinder.Revision revision =
          edgeBirthsByClientFqn.getOrDefault(pair.key().client(), Map.of()).get(serverSimpleName);
      if (revision != null) {
        edgeBirthByPair.put(pair.key(), revision);
      }
    }

    // Independent change frequency: how often each class changes on its own, the null model against
    // which a pair's co-change is judged coincidental or not. Counted over the pair's own full
    // filtered history, not gated by edge birth (a churn baseline, not a ripple-window statistic).
    Map<String, Integer> freqByFqn = new LinkedHashMap<>();
    for (Transaction transaction : survivors) {
      for (String entity : transaction.entities()) {
        freqByFqn.merge(entity, 1, Integer::sum);
      }
    }

    Map<PairKey, List<CommitClassification>> classificationsByPair = new LinkedHashMap<>();
    for (PairMetrics pair : pairs) {
      classificationsByPair.put(pair.key(), new ArrayList<>());
    }

    List<Transaction> relevant =
        survivors.stream().filter(t -> t.entities().stream().anyMatch(serverFqns::contains)).toList();

    AtomicChangeDiffer differ =
        new AtomicChangeDiffer(blobIndex).withSnapshotObserver(snapshotObserver);
    ChangeClassifier classifier = new ChangeClassifier();
    // Each transaction's diff and classification is independent of every other transaction's, and
    // is by far the most expensive step here (AtomicChangeDiffer's Chianti diff, occasionally
    // followed by DispatchResolver's whole-tree symbol resolution). It is fanned out, but capped
    // below the core count: DispatchResolver writes the entire repo tree to disk twice (old and new
    // revision) and parses every file with a fresh symbol solver, so full core-count parallelism
    // means that many whole-repo double-parses live in memory at once. That ran out of a 6 GB heap
    // on a 726-file repo. Per-parse retention is now lower: 8 concurrent whole-tree parses cost
    // about 3-4 GB peak RSS on the ~360-file benchmark fixture. Going past 8 (tested uncapped at 10
    // cores) bought no further wall-time win, so 8 is the ceiling until a bigger fixture says
    // otherwise.
    int parallelism = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));
    ExecutorService pool = Executors.newFixedThreadPool(parallelism);
    try {
      List<Future<List<Map.Entry<PairKey, CommitClassification>>>> futures = new ArrayList<>();
      for (Transaction transaction : relevant) {
        futures.add(pool.submit(() -> classify(root, transaction, pairs, differ, classifier)));
      }
      for (Future<List<Map.Entry<PairKey, CommitClassification>>> future : futures) {
        for (Map.Entry<PairKey, CommitClassification> entry : future.get()) {
          classificationsByPair.get(entry.getKey()).add(entry.getValue());
        }
      }
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      if (cause instanceof UncheckedIOException uio) {
        throw uio.getCause();
      }
      if (cause instanceof IOException io) {
        throw io;
      }
      if (cause instanceof RuntimeException re) {
        throw re;
      }
      throw new IOException(cause);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while analyzing " + root, e);
    } finally {
      pool.shutdown();
    }
    // Restore chronological order within each pair — downstream scoring is order-independent,
    // but this keeps classificationsByPair deterministic regardless of task completion order.
    for (List<CommitClassification> classifications : classificationsByPair.values()) {
      classifications.sort(Comparator.comparing(CommitClassification::commitTime));
    }

    CoChangeJoiner joiner = new CoChangeJoiner();
    CoOccurrenceCalculator coOccurrence = new CoOccurrenceCalculator();
    ReactionLagCalculator reactionLagCalculator = new ReactionLagCalculator();

    // build primary/secondary matrices via depth-2 ripple chains.
    Set<PairKey> allPairs = pairs.stream().map(PairMetrics::key).collect(Collectors.toSet());
    ChangeOrigin changeOrigin = new ChangeOrigin(classificationsByPair, allPairs);
    RippleChainBuilder chainBuilder = new RippleChainBuilder(changeOrigin, allPairs);

    // buildClientCoChanged binary-searches this instead of rescanning all of
    // `survivors` per server commit per pair — survivors is already chronological, so each
    // entity's own commit-time list comes out sorted for free.
    Map<String, List<Instant>> commitTimesByFqn = new LinkedHashMap<>();
    for (Transaction transaction : survivors) {
      for (String entity : transaction.entities()) {
        commitTimesByFqn.computeIfAbsent(entity, k -> new ArrayList<>()).add(transaction.commitTime());
      }
    }

    // Only commits after the edge first existed are counted. When no edge birth is found (the
    // edge predates the walked history), this falls back to the full list, as it did before
    // edge-birth gating existed. Built once, up front, because the report retains it (see
    // AnalysisReport#gatedCommitsByPair).
    Map<PairKey, List<CommitClassification>> gatedByPair = new LinkedHashMap<>();
    for (PairMetrics pair : pairs) {
      EdgeBirthFinder.Revision birth = edgeBirthByPair.get(pair.key());
      List<CommitClassification> serverCommits = classificationsByPair.get(pair.key());
      gatedByPair.put(
          pair.key(),
          birth == null
              ? List.copyOf(serverCommits)
              : serverCommits.stream()
                  .filter(c -> c.commitTime().isAfter(birth.commitTime()))
                  .toList());
    }

    List<PairScore> scores =
        pairs.parallelStream()
            .map(
                pair -> {
                  Optional<EdgeBirthFinder.Revision> edgeBirth =
                      Optional.ofNullable(edgeBirthByPair.get(pair.key()));
                  List<CommitClassification> gated = gatedByPair.get(pair.key());
                  Map<Duration, PropagationMatrix> matrices =
                      joiner.join(
                          pair.key(), gated, survivors, CoChangeJoiner.DEFAULT_DELTA_WINDOWS);

                  // ROSE support/confidence, edge-agnostic like the change frequency.
                  int freqClient = freqByFqn.getOrDefault(pair.key().client(), 0);
                  int freqServer = freqByFqn.getOrDefault(pair.key().server(), 0);
                  int support =
                      coOccurrence.support(survivors, pair.key().client(), pair.key().server());

                  // Reaction-lag distribution over the same edge-gated commits.
                  ReactionLagStats reactionLag =
                      reactionLagCalculator
                          .reactionLag(gated, survivors, pair.key().client(), MAX_REACTION_WINDOW)
                          .orElse(null);

                  // Null model: baseline co-change rate from independent change frequencies.
                  int totalCommits = survivors.size();
                  PropagationMatrix headlineMatrix =
                      matrices.getOrDefault(HEADLINE_WINDOW, new PropagationMatrix(0, 0, 0, 0, 0));
                  NullModel nullModel =
                      NullModel.compute(
                          headlineMatrix.total(),
                          headlineMatrix.coChangeTruth(),
                          freqClient,
                          freqServer,
                          totalCommits);

                  // primary/secondary split.
                  // Build client co-change timeline aligned with gated server commits.
                  List<Boolean> clientCoChanged = buildClientCoChanged(
                      gated, commitTimesByFqn, pair.key().client(), HEADLINE_WINDOW);
                  RippleChainBuilder.PropagationMatrices primSec =
                      chainBuilder.buildMatrices(
                          pair.key().server(), gated, clientCoChanged, HEADLINE_WINDOW);
                  PropagationMatrix primaryMatrix = primSec.primaryMatrix();
                  PropagationMatrix secondaryMatrix = primSec.secondaryMatrix();

                  // passThroughRate and dampingFactor.
                  Double passThroughRate =
                      secondaryMatrix.total() == 0
                          ? null
                          : (double) (secondaryMatrix.tp() + secondaryMatrix.fn())
                              / secondaryMatrix.total();
                  Double dampingFactor = passThroughRate == null ? null : 1.0 - passThroughRate;

                  return new PairScore(
                      pair.key(),
                      matrices,
                      HEADLINE_WINDOW,
                      pair.clientMethodCount(),
                      pair.sumImplAlpha(),
                      pair.sumIfaceAlpha(),
                      pair.usedApiSurface().size(),
                      pair.implAccessRatio(),
                      edgeBirth.map(EdgeBirthFinder.Revision::sha).orElse(null),
                      freqClient,
                      freqServer,
                      support,
                      coOccurrence.confidence(support, freqClient),
                      coOccurrence.confidence(support, freqServer),
                      reactionLag,
                      nullModel.p0(),
                      nullModel.expectedFp(),
                      nullModel.lift(),
                      nullModel.pValue(),
                      primaryMatrix,
                      secondaryMatrix,
                      passThroughRate,
                      dampingFactor);
                })
            .collect(Collectors.toCollection(ArrayList::new));
    scores.sort(
        Comparator.comparing((PairScore s) -> s.key().client())
            .thenComparing(s -> s.key().server()));

    return new AnalysisReport(root, filterResult, scores, gatedByPair);
  }

  private static String simpleName(String fqn) {
    int lastDot = fqn.lastIndexOf('.');
    return lastDot < 0 ? fqn : fqn.substring(lastDot + 1);
  }

  /**
   * Builds a boolean timeline aligned with {@code serverCommits}: for each server commit at time
   * {@code t}, whether the client co-changed within {@code delta} of {@code t}. {@code
   * commitTimesByFqn} holds every entity's own commit times, sorted ascending. It is built once for
   * the whole run (see {@link #analyze}), so this binary-searches instead of rescanning every
   * survivor commit per server commit per pair.
   */
  static List<Boolean> buildClientCoChanged(
      List<CommitClassification> serverCommits,
      Map<String, List<Instant>> commitTimesByFqn,
      String clientFqn,
      Duration delta) {
    List<Instant> clientCommitTimes = commitTimesByFqn.getOrDefault(clientFqn, List.of());
    List<Boolean> result = new ArrayList<>(serverCommits.size());
    for (CommitClassification cc : serverCommits) {
      Instant windowStart = cc.commitTime().minus(delta);
      Instant windowEnd = cc.commitTime().plus(delta);
      int firstAtOrAfterStart = lowerBound(clientCommitTimes, windowStart);
      boolean coChanged =
          firstAtOrAfterStart < clientCommitTimes.size()
              && !clientCommitTimes.get(firstAtOrAfterStart).isAfter(windowEnd);
      result.add(coChanged);
    }
    return result;
  }

  /** Index of the first element {@code >= target} in a sorted list (the same as C++'s lower_bound). */
  private static int lowerBound(List<Instant> sortedTimes, Instant target) {
    int lo = 0;
    int hi = sortedTimes.size();
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (sortedTimes.get(mid).isBefore(target)) {
        lo = mid + 1;
      } else {
        hi = mid;
      }
    }
    return lo;
  }

  private static List<Map.Entry<PairKey, CommitClassification>> classify(
      Path root,
      Transaction transaction,
      List<PairMetrics> pairs,
      AtomicChangeDiffer differ,
      ChangeClassifier classifier) {
    try {
      List<AtomicChange> changes = differ.diff(root, transaction);
      List<Map.Entry<PairKey, CommitClassification>> results = new ArrayList<>();
      for (PairMetrics pair : pairs) {
        if (!transaction.entities().contains(pair.key().server())) {
          continue;
        }
        CommitClassification classification = classifier.classifyCommit(transaction, changes, pair);
        if (!classification.changes().isEmpty()) {
          results.add(Map.entry(pair.key(), classification));
        }
      }
      return results;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
