package chc.replay;

import chc.replay.HistoricalReplay.RankedCandidate;
import chc.replay.HistoricalReplay.SeedResult;
import chc.validate.TemporalSplit;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

final class ReplayReport {

  private static final int BOOTSTRAP_SAMPLES = 10_000;

  record Interval(double lower, double upper) {}

  record Summary(
      String repo, int seeds, int zeroCandidateSeeds, int evaluatedSeeds, int k,
      Map<String, Double> hitsPer10, Double deltaVsBestHistory, Interval deltaCi95) {}

  record Report(
      Summary summary, double cut, String cutTime, int trainTransactions, int testTransactions,
      int maxSeeds, String currentScore, List<SeedResult> seeds) {}

  private ReplayReport() {}

  static void write(Path out, String repo, int k, int maxSeeds, TemporalSplit split,
      List<SeedResult> allSeeds) throws IOException {
    List<SeedResult> evaluated = allSeeds.stream().filter(s -> s.candidateCount() > 0).toList();
    Map<String, Double> rates = new LinkedHashMap<>();
    for (String ranker : HistoricalReplay.RANKERS) {
      int hits = evaluated.stream().mapToInt(s -> hits(s, ranker)).sum();
      rates.put(ranker, evaluated.isEmpty() ? null : rate(hits, evaluated.size(), k));
    }
    Double delta = evaluated.isEmpty() ? null
        : rates.get("current") - Math.max(rates.get("support"), rates.get("confidence"));
    Interval ci = evaluated.isEmpty() ? null : bootstrap(evaluated, k);
    Summary summary = new Summary(repo, allSeeds.size(), allSeeds.size() - evaluated.size(),
        evaluated.size(), k, rates, delta, ci);
    Report report = new Report(summary, split.cut(),
        split.cutTime() == null ? null : split.cutTime().toString(),
        split.train().size(), split.test().size(), maxSeeds, "idcNetXCocc", allSeeds);

    Files.createDirectories(out);
    new ObjectMapper().writerWithDefaultPrettyPrinter()
        .writeValue(out.resolve("replay.json").toFile(), report);
    Files.writeString(out.resolve("replay-summary.tsv"), tsv(summary));
    Files.writeString(out.resolve("replay.md"), markdown(summary, report));
  }

  private static Interval bootstrap(List<SeedResult> evaluated, int k) {
    int size = evaluated.size();
    int[] current = evaluated.stream().mapToInt(s -> hits(s, "current")).toArray();
    int[] support = evaluated.stream().mapToInt(s -> hits(s, "support")).toArray();
    int[] confidence = evaluated.stream().mapToInt(s -> hits(s, "confidence")).toArray();
    Random random = new Random(13);
    double[] samples = new double[BOOTSTRAP_SAMPLES];
    for (int i = 0; i < samples.length; i++) {
      int currentHits = 0;
      int supportHits = 0;
      int confidenceHits = 0;
      for (int draw = 0; draw < size; draw++) {
        int seed = random.nextInt(size);
        currentHits += current[seed];
        supportHits += support[seed];
        confidenceHits += confidence[seed];
      }
      samples[i] = rate(currentHits - Math.max(supportHits, confidenceHits), size, k);
    }
    Arrays.sort(samples);
    return new Interval(samples[249], samples[9749]);
  }

  private static int hits(SeedResult seed, String ranker) {
    return (int) seed.rankings().get(ranker).stream().filter(RankedCandidate::hit).count();
  }

  private static double rate(int hits, int seeds, int k) {
    return 10.0 * hits / ((long) seeds * k);
  }

  private static String metric(Double value) {
    return value == null ? "NA" : String.format(Locale.ROOT, "%.6f", value);
  }

  private static String tsv(Summary s) {
    return String.join("\t", "repo", "seeds", "zero_candidate_seeds", "evaluated_seeds", "k",
        "support_hits_per_10", "confidence_hits_per_10", "current_hits_per_10",
        "random_hits_per_10", "delta_vs_best_history", "delta_ci95_lower", "delta_ci95_upper") + "\n"
        + String.join("\t", s.repo(), Integer.toString(s.seeds()), Integer.toString(s.zeroCandidateSeeds()),
            Integer.toString(s.evaluatedSeeds()), Integer.toString(s.k()),
            metric(s.hitsPer10().get("support")), metric(s.hitsPer10().get("confidence")),
            metric(s.hitsPer10().get("current")), metric(s.hitsPer10().get("random")),
            metric(s.deltaVsBestHistory()), metric(s.deltaCi95() == null ? null : s.deltaCi95().lower()),
            metric(s.deltaCi95() == null ? null : s.deltaCi95().upper())) + "\n";
  }

  private static String markdown(Summary s, Report report) {
    String interval = s.deltaCi95() == null ? "NA"
        : "[" + metric(s.deltaCi95().lower()) + ", " + metric(s.deltaCi95().upper()) + "]";
    return """
        # Historical API replay

        %s had %d seeds at cut %s (cap %d). %d had no parent candidates and were excluded
        from the metric. Each of the %d evaluated seeds contributed %d review slots per ranker.
        An unfilled slot contributed zero hits.

        | Ranker | Verified hits per 10 review slots |
        | --- | ---: |
        | Past support | %s |
        | Past confidence | %s |
        | Current (IDC net × CoCC) | %s |
        | Random | %s |

        The current ranker's delta versus the better history baseline was %s.
        The descriptive 95%% paired percentile bootstrap interval over seeds was %s
        (10,000 resamples, choosing the better history baseline within each resample).

        Candidate references and CoCC come from the seed's first parent. IDC volatility and
        co-change use parent-reachable commits with strictly earlier commit timestamps.
        Confidence is P(candidate edited given seed type edited), so it orders candidates
        like support for each seed. Score ties use class name order.

        Follow-ups are verified by changed code lines within the candidate class containing
        the member or type identifier. The window covers the seed and its descendants among
        the next five chronological commits, by the same author within seven days. This is
        an offline proxy for a shared PR and can credit incidental identifier matches.

        The signal is kept if the delta reaches +1 hit per 10 review slots on most repositories.
        This report covers one repository.
        """.formatted(s.repo(), s.seeds(), report.cut(), report.maxSeeds(), s.zeroCandidateSeeds(),
        s.evaluatedSeeds(), s.k(), metric(s.hitsPer10().get("support")),
        metric(s.hitsPer10().get("confidence")), metric(s.hitsPer10().get("current")),
        metric(s.hitsPer10().get("random")), metric(s.deltaVsBestHistory()), interval);
  }
}
