package chc.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import chc.classmetrics.Abstractness;
import chc.classmetrics.ClassMetrics;
import chc.hotspot.HotspotDigestEntry;
import chc.hotspot.HotspotFinding;
import chc.hotspot.HotspotType;
import chc.idc.IdcScore;
import chc.idc.VolatilityTable;
import chc.sgc.SgcProfile;
import chc.patterns.PatternEffect;
import chc.patterns.PatternInstance;
import chc.patterns.PatternRole;
import chc.patterns.PatternType;
import chc.rank.CalibratedRanker;
import chc.rank.CalibrationCard;
import chc.validate.Scorecard;
import chc.validate.ScorecardEntry;
import chc.validate.TemporalSplit;
import chc.validate.Verdict;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuditReportTest {

  @TempDir Path tempDir;

  private AuditReport sampleReport() {
    List<ClassMetrics> classMetrics =
        List.of(
            new ClassMetrics("pkg.Server", 3, 2, 5, 1, 4, 4, 0, 1, 2, 1, 0.667, 0.5, 0.667,
                Abstractness.CONCRETE, 4, 0.667));

    List<HotspotFinding> hotspots =
        List.of(new HotspotFinding(HotspotType.UNSTABLE_INTERFACE, Set.of("pkg.Server")));

    List<PatternInstance> patterns =
        List.of(
            new PatternInstance(
                PatternType.SINGLETON,
                java.util.Map.of(PatternRole.INSTANCE_HOLDER, Set.of("pkg.Config"))));

    Scorecard scorecard =
        new Scorecard(
            List.of(
                new ScorecardEntry(
                    "usedApiSurfaceSize", 0.4, 0.7, 1, 0.6, null, null, 0.9, 20, Verdict.PREDICTIVE),
                new ScorecardEntry(
                    "sloc", Double.NaN, Double.NaN, 1, null, null, null, Double.NaN, 2,
                    Verdict.INSUFFICIENT_EVIDENCE)));

    VolatilityTable volatility =
        VolatilityTable.fromCounts(
            Map.of("pkg.Server", new VolatilityTable.Counts(1, 4)), VolatilityTable.DEFAULT_ALPHA);
    List<IdcScore> idcScores = List.of(new IdcScore("pkg.Client", 1, 0.3, 0.5, 0.6, 0.0, 0.2));
    List<SgcProfile> sgcProfiles =
        List.of(
            new SgcProfile("pkg.Client", 3, new int[] {1, 2, 0, 0, 0}),
            new SgcProfile("pkg.Server", 0, new int[5]));

    Scorecard scorecardHoldout =
        new Scorecard(
            List.of(
                new ScorecardEntry(
                    "usedApiSurfaceSize", 0.1, 0.55, 1, 0.5, null, null, 0.8, 6,
                    Verdict.INSUFFICIENT_EVIDENCE),
                new ScorecardEntry(
                    "sloc", Double.NaN, Double.NaN, 1, null, null, null, Double.NaN, 0,
                    Verdict.INSUFFICIENT_EVIDENCE)));
    TemporalSplit.Summary holdout =
        new TemporalSplit.Summary(0.7, Instant.parse("2021-06-01T00:00:00Z"), 70, 30);

    CalibrationCard calibrationCard = CalibrationCard.from(scorecardHoldout, holdout);
    var ranking = new CalibratedRanker().rank(List.of(), calibrationCard);

    return new AuditReport(
        classMetrics, hotspots, patterns, scorecard, List.of(), 0.125, List.of(), idcScores,
        volatility, scorecardHoldout, holdout, sgcProfiles, calibrationCard, ranking,
        List.of(new HotspotDigestEntry(
            "pkg.Server", List.of(HotspotType.UNSTABLE_INTERFACE), 1, null, 1)));
  }

  @Test
  void jsonWriterEmitsAllSectionsAndNullsNaN() throws Exception {
    AuditReport report = sampleReport();
    Path outFile = tempDir.resolve("audit.json");
    new AuditJsonWriter().write(report, outFile);

    JsonNode root = new ObjectMapper().readTree(outFile.toFile());

    assertThat(root.get("classMetrics")).hasSize(1);
    assertThat(root.get("classMetrics").get(0).get("classFqn").asText()).isEqualTo("pkg.Server");
    assertThat(root.get("classMetrics").get(0).get("abstractness").asText()).isEqualTo("CONCRETE");

    assertThat(root.get("hotspots")).hasSize(1);
    assertThat(root.get("hotspots").get(0).get("type").asText()).isEqualTo("UNSTABLE_INTERFACE");
    assertThat(root.get("hotspots").get(0).get("members")).hasSize(1);

    assertThat(root.get("patterns")).hasSize(1);
    assertThat(root.get("patterns").get(0).get("type").asText()).isEqualTo("SINGLETON");
    assertThat(root.get("patterns").get(0).get("roles").get("INSTANCE_HOLDER").get(0).asText())
        .isEqualTo("pkg.Config");

    JsonNode digest = root.get("hotspotDigest");
    assertThat(digest).hasSize(1);
    assertThat(digest.get(0).get("entity").asText()).isEqualTo("pkg.Server");
    assertThat(digest.get(0).get("flags").get(0).asText()).isEqualTo("UNSTABLE_INTERFACE");
    assertThat(digest.get(0).get("findingCount").asInt()).isEqualTo(1);
    assertThat(digest.get(0).get("coChangeSupport").isNull()).isTrue();
    assertThat(digest.get(0).get("structuralDependents").asInt()).isEqualTo(1);

    List<String> topLevelKeys = new ArrayList<>();
    root.fieldNames().forEachRemaining(topLevelKeys::add);
    assertThat(topLevelKeys.get(topLevelKeys.size() - 1))
        .as("hotspotDigest is appended after calibrationCard")
        .isEqualTo("hotspotDigest");

    JsonNode scorecard = root.get("scorecard");
    assertThat(scorecard).hasSize(2);
    JsonNode predictive = scorecard.get(0);
    assertThat(predictive.get("name").asText()).isEqualTo("usedApiSurfaceSize");
    assertThat(predictive.get("verdict").asText()).isEqualTo("PREDICTIVE");
    assertThat(predictive.get("precisionAtThreshold").isNull()).isTrue();

    JsonNode insufficient = scorecard.get(1);
    assertThat(insufficient.get("rho").isNull()).as("NaN rho serializes as null").isTrue();
    assertThat(insufficient.get("auc").isNull()).as("NaN auc serializes as null").isTrue();
    assertThat(insufficient.get("verdict").asText()).isEqualTo("INSUFFICIENT_EVIDENCE");

    JsonNode idc = root.get("idc");
    assertThat(idc).hasSize(1);
    assertThat(idc.get(0).get("clientFqn").asText()).isEqualTo("pkg.Client");
    assertThat(idc.get(0).get("outDegree").asInt()).isEqualTo(1);
    assertThat(idc.get(0).get("idc").asDouble()).isEqualTo(0.3);
    assertThat(idc.get(0).get("idcUnweighted").asDouble()).isEqualTo(0.5);
    assertThat(idc.get(0).get("idcShield").asDouble()).isEqualTo(0.6);
    assertThat(idc.get(0).get("idcCounterfactual").asDouble()).isCloseTo(0.9, within(1e-12));
    assertThat(idc.get(0).get("idcDecoupling").asDouble()).isCloseTo(0.6 / 0.9, within(1e-12));
    assertThat(idc.get(0).get("idcAbsorbed").asDouble()).isEqualTo(0.0);
    assertThat(idc.get(0).get("idcUsage").asDouble()).isEqualTo(0.2);
    assertThat(idc.get(0).get("idcNet").asDouble()).isCloseTo(0.3 * (1 - 0.6 / 0.9), within(1e-12));

    JsonNode sgc = root.get("sgc");
    assertThat(sgc).hasSize(2);
    assertThat(sgc.get(0).get("clientFqn").asText()).isEqualTo("pkg.Client");
    assertThat(sgc.get(0).get("outDegree").asInt()).isEqualTo(3);
    assertThat(sgc.get(0).get("counts")).hasSize(5);
    assertThat(sgc.get(0).get("counts").get(1).asInt()).isEqualTo(2);
    assertThat(sgc.get(0).get("meanGrade").asDouble()).isCloseTo(5.0 / 3.0, within(1e-12));
    assertThat(sgc.get(0).get("unstableShare").asDouble()).isCloseTo(2.0 / 3.0, within(1e-12));
    assertThat(sgc.get(0).get("severeShare").asDouble()).isEqualTo(0.0);
    assertThat(sgc.get(0).get("maxGrade").asInt()).isEqualTo(2);
    assertThat(sgc.get(0).get("maxGradeLetter").asText()).isEqualTo("B");
    // an empty profile (no outgoing relation) gets an explicit null, not a missing field
    assertThat(sgc.get(1).get("clientFqn").asText()).isEqualTo("pkg.Server");
    assertThat(sgc.get(1).get("maxGrade").asInt()).isEqualTo(0);
    assertThat(sgc.get(1).get("maxGradeLetter").isNull()).isTrue();

    JsonNode volatility = root.get("volatility");
    assertThat(volatility).hasSize(1);
    assertThat(volatility.get(0).get("fqn").asText()).isEqualTo("pkg.Server");
    assertThat(volatility.get(0).get("interfaceChanging").asInt()).isEqualTo(1);
    assertThat(volatility.get(0).get("touching").asInt()).isEqualTo(4);

    JsonNode idcPrior = root.get("idcPrior");
    assertThat(idcPrior.get("p0").asDouble()).isEqualTo(0.25);
    assertThat(idcPrior.get("alpha").asDouble()).isEqualTo(VolatilityTable.DEFAULT_ALPHA);
    assertThat(idcPrior.get("alphaSource").asText()).isEqualTo("override");

    JsonNode scorecardHoldout = root.get("scorecardHoldout");
    assertThat(scorecardHoldout).hasSize(2);
    assertThat(scorecardHoldout.get(0).get("name").asText()).isEqualTo("usedApiSurfaceSize");
    assertThat(scorecardHoldout.get(0).get("n").asInt()).isEqualTo(6);
    assertThat(scorecardHoldout.get(0).get("auc").asDouble()).isEqualTo(0.55);
    assertThat(scorecardHoldout.get(1).get("auc").isNull()).isTrue();

    JsonNode holdout = root.get("holdout");
    assertThat(holdout.get("cut").asDouble()).isEqualTo(0.7);
    assertThat(holdout.get("cutTime").asText()).isEqualTo("2021-06-01T00:00:00Z");
    assertThat(holdout.get("trainTransactions").asInt()).isEqualTo(70);
    assertThat(holdout.get("testTransactions").asInt()).isEqualTo(30);
  }

  @Test
  void jsonWriterDoesNotCrashOnInsufficientEvidencePatternEffect() throws Exception {
    List<ClassMetrics> classMetrics =
        List.of(
            new ClassMetrics("pkg.Server", 3, 2, 5, 1, 4, 4, 0, 1, 2, 1, 0.667, 0.5, 0.667,
                Abstractness.CONCRETE, 4, 0.667));
    PatternEffect insufficientEffect =
        new PatternEffect(
            PatternType.SINGLETON,
            PatternRole.INSTANCE_HOLDER,
            3,
            2,
            null,
            null,
            null,
            null,
            null,
            null,
            "INSUFFICIENT_EVIDENCE");
    TemporalSplit.Summary emptyHoldout = new TemporalSplit.Summary(0.7, null, 0, 0);
    CalibrationCard emptyCard = CalibrationCard.from(new Scorecard(List.of()), emptyHoldout);
    AuditReport report =
        new AuditReport(
            classMetrics, List.of(), List.of(), new Scorecard(List.of()),
            List.of(insufficientEffect), 0.125, List.of(), List.of(),
            VolatilityTable.fromCounts(Map.of(), VolatilityTable.DEFAULT_ALPHA),
            new Scorecard(List.of()), emptyHoldout, List.of(), emptyCard,
            new CalibratedRanker().rank(List.of(), emptyCard),
            List.of());
    Path outFile = tempDir.resolve("audit-insufficient.json");

    new AuditJsonWriter().write(report, outFile);

    JsonNode root = new ObjectMapper().readTree(outFile.toFile());
    JsonNode effect = root.get("patternEffect").get(0);
    assertThat(effect.get("popMedianAbsorption").isNull()).isTrue();
    assertThat(effect.get("verdict").asText()).isEqualTo("INSUFFICIENT_EVIDENCE");

    assertThat(root.get("idc")).isEmpty();
    assertThat(root.get("volatility")).isEmpty();
    assertThat(root.get("idcPrior").get("p0").isNull())
        .as("empty history -> honest-null p0")
        .isTrue();
    assertThat(root.get("scorecardHoldout")).isEmpty();
    assertThat(root.get("holdout").get("cutTime").isNull())
        .as("empty history -> no cut instant")
        .isTrue();
  }

  @Test
  void htmlWriterEmitsReadableSummaryWithAllSections() throws Exception {
    AuditReport report = sampleReport();
    Path outFile = tempDir.resolve("audit.html");
    new AuditHtmlWriter().write(report, outFile);

    String html = Files.readString(outFile);

    assertThat(html).contains("pkg.Server");
    assertThat(html).contains("UNSTABLE_INTERFACE");
    assertThat(html).contains("SINGLETON");
    assertThat(html).contains("pkg.Config");
    assertThat(html).contains("usedApiSurfaceSize");
    assertThat(html).contains("PREDICTIVE");
    assertThat(html).contains("INSUFFICIENT_EVIDENCE");
    assertThat(html).contains("pkg.Client");
    assertThat(html).contains("Impact Dependency Coupling");
    assertThat(html).contains("temporal holdout");
    assertThat(html).contains("2021-06-01T00:00:00Z");
    assertThat(html).contains("70");
  }
}
