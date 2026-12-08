package chc.rank;

import static org.assertj.core.api.Assertions.assertThat;

import chc.validate.Scorecard;
import chc.validate.ScorecardEntry;
import chc.validate.TemporalSplit;
import chc.validate.Verdict;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalibrationCardTest {

  private static final TemporalSplit.Summary HOLDOUT =
      new TemporalSplit.Summary(0.7, Instant.parse("2021-06-01T00:00:00Z"), 70, 30);

  private static ScorecardEntry entry(String name, double auc, int direction, int n, Verdict verdict) {
    return new ScorecardEntry(name, 0.0, auc, direction, 0.5, null, null, 0.9, n, verdict);
  }

  @Test
  void allThreeCandidatesPredictiveAreAllUsedAndCardIsRanked() {
    Scorecard holdout =
        new Scorecard(
            List.of(
                entry("cocc", 0.65, 1, 40, Verdict.PREDICTIVE),
                entry("clientMethodCount", 0.7, 1, 40, Verdict.PREDICTIVE),
                entry("usedApiSurfaceSize", 0.6, 1, 40, Verdict.PREDICTIVE)));

    CalibrationCard card = CalibrationCard.from(holdout, HOLDOUT);

    assertThat(card.status()).isEqualTo(RankStatus.RANKED);
    assertThat(card.candidates()).hasSize(3);
    assertThat(card.candidates()).allMatch(CalibrationCard.CandidateRow::used);
    assertThat(card.candidates()).allMatch(c -> c.reason() == null);
    assertThat(card.candidates().stream().map(CalibrationCard.CandidateRow::name))
        .containsExactly("cocc", "clientMethodCount", "usedApiSurfaceSize");
  }

  @Test
  void aNoSignalCandidateIsDroppedWithAReasonButOthersStillRank() {
    Scorecard holdout =
        new Scorecard(
            List.of(
                entry("cocc", 0.51, 1, 40, Verdict.NO_SIGNAL),
                entry("clientMethodCount", 0.7, 1, 40, Verdict.PREDICTIVE),
                entry("usedApiSurfaceSize", 0.35, -1, 40, Verdict.PREDICTIVE)));

    CalibrationCard card = CalibrationCard.from(holdout, HOLDOUT);

    assertThat(card.status()).isEqualTo(RankStatus.RANKED);
    Map<String, CalibrationCard.CandidateRow> byName =
        card.candidates().stream()
            .collect(java.util.stream.Collectors.toMap(CalibrationCard.CandidateRow::name, c -> c));
    assertThat(byName.get("cocc").used()).isFalse();
    assertThat(byName.get("cocc").reason()).isEqualTo("holdout verdict NO_SIGNAL");
    assertThat(byName.get("clientMethodCount").used()).isTrue();
    assertThat(byName.get("clientMethodCount").reason()).isNull();
    assertThat(byName.get("usedApiSurfaceSize").used()).isTrue();
    assertThat(byName.get("usedApiSurfaceSize").direction()).isEqualTo(-1);
  }

  @Test
  void noPredictiveCandidateRefusesTheCard() {
    Scorecard holdout =
        new Scorecard(
            List.of(
                entry("cocc", 0.51, 1, 40, Verdict.NO_SIGNAL),
                entry("clientMethodCount", 0.3, -1, 5, Verdict.SIZE_CONFOUNDED),
                entry("usedApiSurfaceSize", Double.NaN, 1, 2, Verdict.INSUFFICIENT_EVIDENCE)));

    CalibrationCard card = CalibrationCard.from(holdout, HOLDOUT);

    assertThat(card.status()).isEqualTo(RankStatus.REFUSED);
    assertThat(card.candidates()).noneMatch(CalibrationCard.CandidateRow::used);
  }

  @Test
  void aCandidateMissingFromTheHoldoutScorecardGetsAMissingRowReason() {
    Scorecard holdout =
        new Scorecard(
            List.of(
                entry("cocc", 0.65, 1, 40, Verdict.PREDICTIVE),
                entry("clientMethodCount", 0.7, 1, 40, Verdict.PREDICTIVE)));
    // usedApiSurfaceSize row absent entirely (e.g. an AnalysisReport built before some field existed)

    CalibrationCard card = CalibrationCard.from(holdout, HOLDOUT);

    Map<String, CalibrationCard.CandidateRow> byName =
        card.candidates().stream()
            .collect(java.util.stream.Collectors.toMap(CalibrationCard.CandidateRow::name, c -> c));
    CalibrationCard.CandidateRow missing = byName.get("usedApiSurfaceSize");
    assertThat(missing.used()).isFalse();
    assertThat(missing.reason()).isEqualTo("row missing from holdout scorecard");
    assertThat(missing.auc()).isNull();
    assertThat(missing.direction()).isNull();
    assertThat(missing.verdict()).isNull();
    assertThat(missing.n()).isNull();
    // the other two candidates are still predictive, so the card is still ranked
    assertThat(card.status()).isEqualTo(RankStatus.RANKED);
  }

  @Test
  void controlsAreExactlyTheIdcAndSgcAndCboAndCaHoldoutRowsAndNothingElse() {
    Scorecard holdout =
        new Scorecard(
            List.of(
                entry("cocc", 0.65, 1, 40, Verdict.PREDICTIVE),
                entry("clientMethodCount", 0.7, 1, 40, Verdict.PREDICTIVE),
                entry("usedApiSurfaceSize", 0.6, 1, 40, Verdict.PREDICTIVE),
                entry("idc", 0.4, -1, 40, Verdict.PREDICTIVE),
                entry("idcNet", 0.45, -1, 40, Verdict.NO_SIGNAL),
                entry("sgcEdgeGrade", 0.55, 1, 40, Verdict.NO_SIGNAL),
                entry("sgcMeanGrade", 0.5, 1, 40, Verdict.NO_SIGNAL),
                entry("cbo", 0.3, -1, 40, Verdict.PREDICTIVE),
                entry("ca", 0.52, 1, 40, Verdict.NO_SIGNAL),
                // not controls: cboPrime/ce are class-metric rows but not the two named ones,
                // sloc is neither a candidate nor a control.
                entry("cboPrime", 0.31, -1, 40, Verdict.PREDICTIVE),
                entry("ce", 0.4, -1, 40, Verdict.NO_SIGNAL),
                entry("sloc", 0.6, 1, 40, Verdict.PREDICTIVE)));

    CalibrationCard card = CalibrationCard.from(holdout, HOLDOUT);

    assertThat(card.controls().stream().map(CalibrationCard.ControlRow::name))
        .containsExactlyInAnyOrder("idc", "idcNet", "sgcEdgeGrade", "sgcMeanGrade", "cbo", "ca");
  }

  @Test
  void cardCarriesTheHoldoutSummaryUnchanged() {
    Scorecard holdout = new Scorecard(List.of());
    CalibrationCard card = CalibrationCard.from(holdout, HOLDOUT);

    assertThat(card.holdout()).isEqualTo(HOLDOUT);
    assertThat(card.status()).isEqualTo(RankStatus.REFUSED);
    assertThat(card.candidates()).hasSize(3);
    assertThat(card.candidates()).allMatch(c -> "row missing from holdout scorecard".equals(c.reason()));
  }
}
