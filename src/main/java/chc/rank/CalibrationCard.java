package chc.rank;

import chc.score.RepoScorer;
import chc.validate.Scorecard;
import chc.validate.ScorecardEntry;
import chc.validate.TemporalSplit;
import chc.validate.Verdict;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The per-repo calibration story behind {@code ranking.json}: a fixed candidate list gated by its
 * own holdout verdict, plus the controls that are named but never ranked. It is built once per
 * audit from the holdout scorecard ({@link chc.report.AuditReport#scorecardHoldout()}, the
 * calibration window), and never from the in-sample scorecard, so a repo's ranking rule is chosen
 * without looking at the window it is later scored on. Only the gating verdicts come from the
 * calibration window; the ranked values themselves are the current structural snapshot, computed
 * separately by {@link CalibratedRanker}.
 *
 * @param candidates the fixed list {@code cocc}, {@code clientMethodCount},
 *     {@code usedApiSurfaceSize}, in that order; always exactly 3 rows, whether or not they are
 *     usable on this repo
 * @param controls holdout rows named for context only ({@code idc*}, {@code sgc*}, {@code cbo},
 *     {@code ca}); never moved, never ranked
 * @param status {@link RankStatus#REFUSED} when no candidate is usable
 * @param rule fixed human-readable description of the ranking rule
 * @param label fixed human-readable description of the ground-truth label the holdout verdicts
 *     were scored against
 * @param holdout the temporal split the holdout scorecard (and so this card) was built on
 */
public record CalibrationCard(
    List<CandidateRow> candidates,
    List<ControlRow> controls,
    RankStatus status,
    String rule,
    String label,
    TemporalSplit.Summary holdout) {

  /** The fixed candidate list; order matches the card's own {@code candidates}. */
  private static final List<String> CANDIDATE_NAMES =
      List.of("cocc", "clientMethodCount", "usedApiSurfaceSize");

  public CalibrationCard {
    candidates = List.copyOf(candidates);
    controls = List.copyOf(controls);
  }

  /**
   * One fixed candidate's holdout gate. {@code used} is {@code true} iff {@code verdict ==
   * PREDICTIVE}; {@code reason} explains why not otherwise ({@code null} when used).
   */
  public record CandidateRow(
      String name, Double auc, Integer direction, Verdict verdict, Integer n, boolean used,
      String reason) {}

  /** One named-only control row: reported, never ranked. */
  public record ControlRow(String name, double auc, int direction, Verdict verdict, int n) {}

  /** Builds the card from the holdout scorecard and the split it was trained/tested on. */
  public static CalibrationCard from(Scorecard scorecardHoldout, TemporalSplit.Summary holdout) {
    Map<String, ScorecardEntry> byName = new LinkedHashMap<>();
    for (ScorecardEntry entry : scorecardHoldout.entries()) {
      byName.put(entry.name(), entry);
    }

    List<CandidateRow> candidates = new ArrayList<>();
    for (String name : CANDIDATE_NAMES) {
      ScorecardEntry entry = byName.get(name);
      if (entry == null) {
        candidates.add(
            new CandidateRow(name, null, null, null, null, false, "row missing from holdout scorecard"));
        continue;
      }
      boolean used = entry.verdict() == Verdict.PREDICTIVE;
      String reason = used ? null : "holdout verdict " + entry.verdict();
      candidates.add(
          new CandidateRow(
              name, entry.auc(), entry.direction(), entry.verdict(), entry.n(), used, reason));
    }

    List<ControlRow> controls = new ArrayList<>();
    for (ScorecardEntry entry : scorecardHoldout.entries()) {
      if (isControl(entry.name())) {
        controls.add(
            new ControlRow(entry.name(), entry.auc(), entry.direction(), entry.verdict(), entry.n()));
      }
    }

    boolean anyUsed = candidates.stream().anyMatch(CandidateRow::used);
    RankStatus status = anyUsed ? RankStatus.RANKED : RankStatus.REFUSED;

    String rule =
        "Candidates are the fixed list cocc, clientMethodCount, usedApiSurfaceSize. "
            + "A candidate is used only when its holdout scorecard verdict is PREDICTIVE, "
            + "and it is oriented by that row's holdout direction. A pair's score is the "
            + "equal-weight mean of its percentile ranks on the used candidates. Nothing is "
            + "fitted.";
    String label =
        "coChangeTruth() > 0 within the "
            + RepoScorer.HEADLINE_WINDOW.toDays()
            + "-day headline window (RepoScorer.HEADLINE_WINDOW), scored on the holdout test "
            + "window (TemporalSplit#test()).";

    return new CalibrationCard(candidates, controls, status, rule, label, holdout);
  }

  private static boolean isControl(String name) {
    return name.equals("cbo") || name.equals("ca") || name.startsWith("idc") || name.startsWith("sgc");
  }
}
