package chc.report;

import chc.classmetrics.ClassMetrics;
import chc.hotspot.HotspotDigestEntry;
import chc.hotspot.HotspotFinding;
import chc.idc.IdcScore;
import chc.idc.VolatilityTable;
import chc.rank.CalibrationCard;
import chc.sgc.SgcCalculator;
import chc.sgc.SgcProfile;
import chc.patterns.PatternEffect;
import chc.patterns.PatternInstance;
import chc.validate.ScorecardEntry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;

/** Serializes an {@link AuditReport} as a single JSON file: {@code classMetrics}, {@code
 * hotspots}, {@code patterns}, {@code scorecard}, {@code patternEffect}, {@code idc}, {@code
 * volatility} arrays, plus an {@code idcPrior} object. NaN scorecard values (insufficient data)
 * are written as {@code null}, matching {@link chc.validate.ValidationJsonWriter}. */
public final class AuditJsonWriter {

  private final ObjectMapper mapper =
      new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

  public void write(AuditReport report, Path outFile) throws IOException {
    ObjectNode root = mapper.createObjectNode();

    root.put("couplingFactor", report.couplingFactor());

    ArrayNode classMetrics = root.putArray("classMetrics");
    for (ClassMetrics cm : report.classMetrics()) {
      classMetrics.add(describe(cm));
    }

    ArrayNode hotspots = root.putArray("hotspots");
    for (HotspotFinding finding : report.hotspots()) {
      hotspots.add(describe(finding));
    }

    ArrayNode patterns = root.putArray("patterns");
    for (PatternInstance instance : report.patterns()) {
      patterns.add(describe(instance));
    }

    ArrayNode scorecard = root.putArray("scorecard");
    for (ScorecardEntry entry : report.scorecard().entries()) {
      scorecard.add(describe(entry));
    }

    ArrayNode patternEffect = root.putArray("patternEffect");
    for (PatternEffect effect : report.patternEffects()) {
      patternEffect.add(describe(effect));
    }

    ArrayNode coccPairs = root.putArray("coccPairs");
    for (CoCCPair pair : report.coccPairs()) {
      ObjectNode node = mapper.createObjectNode();
      node.put("client", pair.client());
      node.put("server", pair.server());
      putDoubleOrNull(node, "cocc", pair.cocc());
      coccPairs.add(node);
    }

    ArrayNode idc = root.putArray("idc");
    for (IdcScore score : report.idcScores()) {
      idc.add(describe(score));
    }

    ArrayNode sgc = root.putArray("sgc");
    for (SgcProfile profile : report.sgcProfiles()) {
      sgc.add(describe(profile));
    }

    VolatilityTable volatility = report.volatility();
    ArrayNode volatilityNode = root.putArray("volatility");
    for (String fqn : volatility.servers()) {
      ObjectNode node = mapper.createObjectNode();
      node.put("fqn", fqn);
      node.put("interfaceChanging", volatility.interfaceChanging(fqn));
      node.put("touching", volatility.touching(fqn));
      putDoubleOrNull(node, "vHat", volatility.vHat(fqn));
      volatilityNode.add(node);
    }

    ObjectNode idcPrior = root.putObject("idcPrior");
    putDoubleOrNull(idcPrior, "p0", volatility.p0());
    idcPrior.put("alpha", volatility.alpha());
    idcPrior.put("alphaSource", volatility.alphaSource().jsonName());

    ArrayNode scorecardHoldout = root.putArray("scorecardHoldout");
    for (ScorecardEntry entry : report.scorecardHoldout().entries()) {
      scorecardHoldout.add(describe(entry));
    }

    ObjectNode holdout = root.putObject("holdout");
    holdout.put("cut", report.holdout().cut());
    if (report.holdout().cutTime() == null) {
      holdout.putNull("cutTime");
    } else {
      holdout.put("cutTime", report.holdout().cutTime().toString());
    }
    holdout.put("trainTransactions", report.holdout().trainTransactions());
    holdout.put("testTransactions", report.holdout().testTransactions());

    // Appended last so every pre-existing key above stays byte-identical
    root.set("calibrationCard", describe(report.calibrationCard()));

    // Ranked hotspot digest (chc.hotspot.HotspotDigest): appended after calibrationCard so every
    // earlier key stays byte-identical. Exception: hotspots[].members is now emitted in sorted
    // order (HotspotFinding sorts members for determinism); same set contents, only order changed.
    ArrayNode hotspotDigest = root.putArray("hotspotDigest");
    for (HotspotDigestEntry entry : report.hotspotDigest()) {
      hotspotDigest.add(describe(entry));
    }

    mapper.writerWithDefaultPrettyPrinter().writeValue(outFile.toFile(), root);
  }

  private ObjectNode describe(ClassMetrics cm) {
    ObjectNode node = mapper.createObjectNode();
    node.put("classFqn", cm.classFqn());
    node.put("cbo", cm.cbo());
    node.put("cboPrime", cm.cboPrime());
    node.put("rfc", cm.rfc());
    node.put("lcom", cm.lcom());
    node.put("wmc", cm.wmc());
    node.put("wmc_cc", cm.wmc_cc());
    node.put("noc", cm.noc());
    node.put("dit", cm.dit());
    node.put("ce", cm.ce());
    node.put("ca", cm.ca());
    node.put("instability", cm.instability());
    node.put("dlre", cm.dlre());
    node.put("ds", cm.ds());
    node.put("abstractness", cm.abstractness().name());
    node.put("publicApiSurface", cm.publicApiSurface());
    node.put("d", cm.d());
    return node;
  }

  private ObjectNode describe(HotspotDigestEntry entry) {
    ObjectNode node = mapper.createObjectNode();
    node.put("entity", entry.entity());
    ArrayNode flags = node.putArray("flags");
    entry.flags().forEach(flag -> flags.add(flag.name()));
    node.put("findingCount", entry.findingCount());
    if (entry.coChangeSupport() == null) {
      node.putNull("coChangeSupport");
    } else {
      node.put("coChangeSupport", entry.coChangeSupport());
    }
    if (entry.structuralDependents() == null) {
      node.putNull("structuralDependents");
    } else {
      node.put("structuralDependents", entry.structuralDependents());
    }
    return node;
  }

  private ObjectNode describe(HotspotFinding finding) {
    ObjectNode node = mapper.createObjectNode();
    node.put("type", finding.type().name());
    ArrayNode members = node.putArray("members");
    finding.members().forEach(members::add);
    return node;
  }

  private ObjectNode describe(PatternInstance instance) {
    ObjectNode node = mapper.createObjectNode();
    node.put("type", instance.type().name());
    ObjectNode rolesNode = mapper.createObjectNode();
    for (var entry : instance.roles().entrySet()) {
      ArrayNode arr = rolesNode.putArray(entry.getKey().name());
      entry.getValue().forEach(arr::add);
    }
    node.set("roles", rolesNode);
    return node;
  }

  private ObjectNode describe(ScorecardEntry entry) {
    ObjectNode node = mapper.createObjectNode();
    node.put("name", entry.name());
    putDoubleOrNull(node, "rho", entry.rho());
    putDoubleOrNull(node, "auc", entry.auc());
    node.put("direction", entry.direction());
    if (entry.aucGivenSloc() == null) {
      node.putNull("aucGivenSloc");
    } else {
      putDoubleOrNull(node, "aucGivenSloc", entry.aucGivenSloc());
    }
    if (entry.precisionAtThreshold() == null) {
      node.putNull("precisionAtThreshold");
    } else {
      node.put("precisionAtThreshold", entry.precisionAtThreshold());
    }
    if (entry.recallAtThreshold() == null) {
      node.putNull("recallAtThreshold");
    } else {
      node.put("recallAtThreshold", entry.recallAtThreshold());
    }
    putDoubleOrNull(node, "deltaStability", entry.deltaStability());
    node.put("n", entry.n());
    node.put("verdict", entry.verdict().name());
    return node;
  }

  private ObjectNode describe(PatternEffect effect) {
    ObjectNode node = mapper.createObjectNode();
    node.put("pattern", effect.pattern().name());
    node.put("role", effect.role().name());
    node.put("populationN", effect.populationN());
    node.put("controlN", effect.controlN());
    putDoubleOrNull(node, "popMedianAbsorption", effect.popMedianAbsorption());
    putDoubleOrNull(node, "popIqrAbsorption", effect.popIqrAbsorption());
    putDoubleOrNull(node, "ctrlMedianAbsorption", effect.ctrlMedianAbsorption());
    putDoubleOrNull(node, "ctrlIqrAbsorption", effect.ctrlIqrAbsorption());
    putDoubleOrNull(node, "mannWhitneyU", effect.mannWhitneyU());
    putDoubleOrNull(node, "cliffsDelta", effect.cliffsDelta());
    node.put("verdict", effect.verdict());
    return node;
  }

  private ObjectNode describe(SgcProfile profile) {
    ObjectNode node = mapper.createObjectNode();
    node.put("clientFqn", profile.clientFqn());
    node.put("outDegree", profile.outDegree());
    ArrayNode counts = node.putArray("counts");
    for (int n : profile.counts()) {
      counts.add(n);
    }
    putDoubleOrNull(node, "meanGrade", profile.meanGrade());
    putDoubleOrNull(node, "unstableShare", profile.unstableShare());
    putDoubleOrNull(node, "severeShare", profile.severeShare());
    node.put("maxGrade", profile.maxGrade());
    if (profile.maxGrade() > 0) {
      node.put("maxGradeLetter", SgcCalculator.letterGrade(profile.maxGrade()));
    } else {
      node.putNull("maxGradeLetter"); // keep the row fixed-shape, like meanGrade/unstableShare/severeShare
    }
    return node;
  }

  private ObjectNode describe(IdcScore score) {
    ObjectNode node = mapper.createObjectNode();
    node.put("clientFqn", score.clientFqn());
    node.put("outDegree", score.outDegree());
    putDoubleOrNull(node, "idc", score.idc());
    putDoubleOrNull(node, "idcUnweighted", score.idcUnweighted());
    putDoubleOrNull(node, "idcShield", score.shield());
    putDoubleOrNull(node, "idcCounterfactual", score.counterfactual());
    putDoubleOrNull(node, "idcDecoupling", score.decoupling());
    putDoubleOrNull(node, "idcAbsorbed", score.absorbed());
    putDoubleOrNull(node, "idcUsage", score.idcUsage());
    putDoubleOrNull(node, "idcNet", score.net());
    return node;
  }

  private ObjectNode describe(CalibrationCard card) {
    ObjectNode node = mapper.createObjectNode();
    ArrayNode candidates = node.putArray("candidates");
    for (CalibrationCard.CandidateRow row : card.candidates()) {
      ObjectNode candidateNode = mapper.createObjectNode();
      candidateNode.put("name", row.name());
      putNullableDouble(candidateNode, "auc", row.auc());
      if (row.direction() == null) {
        candidateNode.putNull("direction");
      } else {
        candidateNode.put("direction", row.direction());
      }
      if (row.verdict() == null) {
        candidateNode.putNull("verdict");
      } else {
        candidateNode.put("verdict", row.verdict().name());
      }
      if (row.n() == null) {
        candidateNode.putNull("n");
      } else {
        candidateNode.put("n", row.n());
      }
      candidateNode.put("used", row.used());
      if (row.reason() == null) {
        candidateNode.putNull("reason");
      } else {
        candidateNode.put("reason", row.reason());
      }
      candidates.add(candidateNode);
    }

    ArrayNode controls = node.putArray("controls");
    for (CalibrationCard.ControlRow row : card.controls()) {
      ObjectNode controlNode = mapper.createObjectNode();
      controlNode.put("name", row.name());
      putDoubleOrNull(controlNode, "auc", row.auc());
      controlNode.put("direction", row.direction());
      controlNode.put("verdict", row.verdict().name());
      controlNode.put("n", row.n());
      controls.add(controlNode);
    }

    node.put("status", card.status().name());
    node.put("rule", card.rule());
    node.put("label", card.label());

    ObjectNode holdout = node.putObject("holdout");
    holdout.put("cut", card.holdout().cut());
    if (card.holdout().cutTime() == null) {
      holdout.putNull("cutTime");
    } else {
      holdout.put("cutTime", card.holdout().cutTime().toString());
    }
    holdout.put("trainTransactions", card.holdout().trainTransactions());
    holdout.put("testTransactions", card.holdout().testTransactions());

    return node;
  }

  private void putDoubleOrNull(ObjectNode node, String field, double value) {
    if (Double.isNaN(value)) {
      node.putNull(field);
    } else {
      node.put(field, value);
    }
  }

  private void putDoubleOrNull(ObjectNode node, String field, Double value) {
    if (value == null) {
      node.putNull(field);
    } else {
      node.put(field, value);
    }
  }

  /**
   * Like {@link #putDoubleOrNull(ObjectNode, String, Double)}, but also nulls a boxed NaN —
   * {@link CalibrationCard.CandidateRow#auc()} can be a non-null {@code NaN} for an {@code
   * INSUFFICIENT_EVIDENCE} candidate (unlike the pre-existing scorecard rows' own {@code
   * aucGivenSloc}, which this file's original {@link #putDoubleOrNull(ObjectNode, String,
   * Double)} overload must keep treating as: null only, never NaN-checked, so that key's bytes
   * stay unchanged).
   */
  private void putNullableDouble(ObjectNode node, String field, Double value) {
    if (value == null || Double.isNaN(value)) {
      node.putNull(field);
    } else {
      node.put(field, value);
    }
  }
}
