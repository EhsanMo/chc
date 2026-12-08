package chc.explain;

import chc.explain.ExplainRow.CommitUnit;
import chc.explain.ExplainRow.NameChangeUnit;
import chc.explain.ExplainRow.Outcome;
import chc.explain.ExplainRow.ServerChange;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.PrintStream;

/**
 * Serializes one edge's {@link ExplainBuilder.Explanation} as JSON. The hand labelling reads
 * this file: a labeller sees the commit, the changed names with their visibility, whether the client
 * was in reach at the parent, and what the client's own diff did — and writes a kind beside
 * it. The tool's own verdict is present but is not the label.
 */
public final class ExplainJsonWriter {

  private final ObjectMapper mapper = new ObjectMapper();

  public void write(ExplainBuilder.Explanation explanation, PrintStream out) throws IOException {
    out.println(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(toJson(explanation)));
  }

  ObjectNode toJson(ExplainBuilder.Explanation explanation) {
    ObjectNode root = mapper.createObjectNode();
    root.put("repo", explanation.repo());
    root.put("client", explanation.client());
    root.put("server", explanation.server());
    root.put("totalCommits", explanation.totalCommits());
    root.put("survivingCommits", explanation.survivingCommits());
    root.put("serverCommits", explanation.serverCommits());
    // Server commits over the 30-entity threshold are kept and flagged rather than dropped.
    root.put("largeServerCommits", explanation.largeServerCommits());
    root.put("usedApiSurfaceSize", explanation.usedApiSurfaceSize());
    put(root, "edgeBirthSha", explanation.edgeBirthSha());

    ObjectNode totals = root.putObject("totals");
    long nameChanges =
        explanation.rows().stream().mapToLong(r -> r.units().size()).sum();
    totals.put("nameChangeUnits", nameChanges);
    totals.put("reachedAtParent", count(explanation, u -> Boolean.TRUE.equals(u.reach().atParent())));
    totals.put("reachDisagreements", count(explanation, u -> u.reach().disagreement()));
    // A client file the parent revision has no path for (nested type, a second top-level class in
    // one file, a source-root mismatch) is not "not reached" — it is not measured. Counted here so
    // it cannot hide inside the negatives.
    totals.put("reachAtParentUnknown", count(explanation, u -> u.reach().atParent() == null));
    totals.put("touched0d", count(explanation, u -> touched(u, "0d")));
    totals.put("touched14d", count(explanation, u -> touched(u, "14d")));
    // The error inventory: what type resolution removed or could not settle. Units with unknown
    // visibility stay eligible, because unknown visibility is not private.
    ObjectNode inventory = root.putObject("errorInventory");
    inventory.put("reachTokenOnly", count(explanation, u -> Boolean.TRUE.equals(u.reach().atParentToken()) && Boolean.FALSE.equals(u.reach().atParent())));
    inventory.put("reachUnresolved", count(explanation, u -> u.reach().atParentUnresolved()));
    inventory.put("touched14dTokenOnly", count(explanation, u -> outcome(u, "14d", Outcome::tokenOnly)));
    inventory.put("touched14dUnresolved", count(explanation, u -> outcome(u, "14d", Outcome::unresolved)));
    inventory.put("unknownVisibilityUnits", count(explanation, u -> u.change().visibilityBefore() == null));
    inventory.put("narrowingLegal", count(explanation, u -> "legal".equals(u.narrowing())));
    inventory.put("narrowingBreaking", count(explanation, u -> "breaking".equals(u.narrowing())));

    // The pair-by-commit cells the primary count is taken over, with the control cells beside
    // them. Formation-period rows are excluded; the excluded count is reported so the exclusion is
    // visible rather than silent.
    ObjectNode t1 = root.putObject("t1PrimeCells");
    t1.put("eligibleCommits", rowCount(explanation, r -> r.unit().eligible()));
    t1.put("excludedFormationPeriod", rowCount(explanation, r -> r.unit().eligible() && r.formationPeriod()));
    t1.put("excludedLargeCommit", rowCount(explanation, r -> r.unit().eligible() && !r.formationPeriod() && r.largeCommit()));
    t1.put("reachedCommits", rowCount(explanation, ExplainJsonWriter::reachConditioned));
    t1.put("touchedChanged14d", rowCount(explanation, r -> reachConditioned(r) && Boolean.TRUE.equals(r.unit().touchedChanged14d())));
    // Both cells share one denominator: the primary count is stated for clients in reach at the
    // parent commit, and the control uses the same client, commit and window. A commit where the
    // client reached nothing that changed belongs to neither cell, not to the control alone.
    t1.put("controlCommits", rowCount(explanation, r -> reachConditioned(r) && !r.unit().controlNames().isEmpty()));
    t1.put("touchedControl14d", rowCount(explanation, r -> reachConditioned(r) && Boolean.TRUE.equals(r.unit().touchedControl14d())));
    // Post-hoc sensitivity cells: reported beside the primary ones.
    ObjectNode sensitivity = root.putObject("t1PrimeSensitivityPostHoc");
    sensitivity.put("touchedChanged14dLatestPrior", rowCount(explanation, r -> reachConditioned(r) && Boolean.TRUE.equals(r.unit().touchedChanged14dLatestPrior())));
    sensitivity.put("eligibleBreakingCommits", rowCount(explanation, r -> primary(r) && r.unit().eligibleBreaking()));
    sensitivity.put("reachedBreakingCommits", rowCount(explanation, r -> primary(r) && !r.unit().reachedChangedBreakingNames().isEmpty()));
    sensitivity.put("touchedChangedBreaking14d", rowCount(explanation, r -> primary(r) && !r.unit().reachedChangedBreakingNames().isEmpty() && Boolean.TRUE.equals(r.unit().touchedChangedBreaking14d())));

    // Sensitivity windows: same denominators as the primary cells, outcome window varied.
    ObjectNode windows = root.putObject("t1PrimeWindowSensitivity");
    for (java.time.Duration w : chc.explain.ExplainBuilder.SENSITIVITY_WINDOWS) {
      String k = w.toDays() + "d";
      ObjectNode cell = windows.putObject(k);
      cell.put("touchedChanged", rowCount(explanation, r -> reachConditioned(r) && Boolean.TRUE.equals(r.unit().touchedChangedByWindow().get(k))));
      cell.put("touchedControl", rowCount(explanation, r -> reachConditioned(r) && !r.unit().controlNames().isEmpty() && Boolean.TRUE.equals(r.unit().touchedControlByWindow().get(k))));
    }

    // Signature-level reach sensitivity: rows that keep an effective name, lenient and strict.
    ObjectNode signature = root.putObject("t1SignatureSensitivity");
    for (String variant : java.util.List.of("lenient", "strict")) {
      boolean lenient = variant.equals("lenient");
      java.util.function.Predicate<ExplainRow> kept = r -> reachConditioned(r)
          && !(lenient ? r.unit().reachedEffectiveLenient() : r.unit().reachedEffectiveStrict()).isEmpty();
      ObjectNode cell = signature.putObject(variant);
      cell.put("reachedCommits", rowCount(explanation, kept));
      cell.put("touchedChanged14d", rowCount(explanation, r -> kept.test(r)
          && Boolean.TRUE.equals(lenient ? r.unit().touchedEffectiveLenient14d() : r.unit().touchedEffectiveStrict14d())));
      cell.put("controlCommits", rowCount(explanation, r -> kept.test(r) && !r.unit().controlNames().isEmpty()));
      cell.put("touchedControl14d", rowCount(explanation, r -> kept.test(r) && Boolean.TRUE.equals(r.unit().touchedControl14d())));
    }
    signature.put("rowsWithUnknownEffectiveness", rowCount(explanation, r -> reachConditioned(r) && r.unit().effectiveUnknown()));

    ArrayNode rows = root.putArray("rows");
    for (ExplainRow row : explanation.rows()) {
      rows.add(row(row));
    }
    return root;
  }

  private ObjectNode row(ExplainRow row) {
    ObjectNode node = mapper.createObjectNode();
    node.put("sha", row.sha());
    node.put("date", row.date());
    put(node, "author", row.author());
    node.put("message", row.message());
    node.put("changedFiles", row.changedFileCount());
    node.put("serverFileTouched", row.serverFileTouched());
    node.put("classifierVerdict", row.classifierVerdict());
    if (row.baseRate() == null) {
      node.putNull("baseRate14d");
    } else {
      node.put("baseRate14d", row.baseRate());
    }
    node.put("formationPeriod", row.formationPeriod());
    node.put("beforeEdgeBirth", row.beforeEdgeBirth());
    node.put("largeCommit", row.largeCommit());
    node.set("commitUnit", commitUnit(row.unit()));

    ArrayNode changes = node.putArray("serverChanges");
    for (ServerChange change : row.serverChanges()) {
      changes.add(change(change));
    }
    ArrayNode units = node.putArray("units");
    for (NameChangeUnit unit : row.units()) {
      units.add(unit(unit));
    }
    return node;
  }

  private ObjectNode commitUnit(CommitUnit unit) {
    ObjectNode node = mapper.createObjectNode();
    node.put("eligible", unit.eligible());
    ArrayNode changed = node.putArray("changedNames");
    unit.changedNames().forEach(changed::add);
    ArrayNode touchedNames = node.putArray("touchedNames");
    unit.touchedNames().forEach(touchedNames::add);
    ArrayNode reached = node.putArray("reachedChangedNames");
    unit.reachedChangedNames().forEach(reached::add);
    ArrayNode control = node.putArray("controlNames");
    unit.controlNames().forEach(control::add);
    put(node, "touchedChanged0d", unit.touchedChanged0d());
    put(node, "touchedChanged14d", unit.touchedChanged14d());
    put(node, "touchedControl0d", unit.touchedControl0d());
    put(node, "touchedControl14d", unit.touchedControl14d());
    put(node, "touchedChanged14dLatestPrior", unit.touchedChanged14dLatestPrior());
    node.put("eligibleBreaking", unit.eligibleBreaking());
    ArrayNode reachedBreaking = node.putArray("reachedChangedBreakingNames");
    unit.reachedChangedBreakingNames().forEach(reachedBreaking::add);
    put(node, "touchedChangedBreaking14d", unit.touchedChangedBreaking14d());
    ArrayNode effLenient = node.putArray("reachedEffectiveLenient");
    unit.reachedEffectiveLenient().forEach(effLenient::add);
    ArrayNode effStrict = node.putArray("reachedEffectiveStrict");
    unit.reachedEffectiveStrict().forEach(effStrict::add);
    node.put("effectiveUnknown", unit.effectiveUnknown());
    put(node, "touchedEffectiveLenient14d", unit.touchedEffectiveLenient14d());
    put(node, "touchedEffectiveStrict14d", unit.touchedEffectiveStrict14d());
    ObjectNode byWindow = node.putObject("windowSensitivity");
    unit.touchedChangedByWindow().forEach((k, v) -> {
      ObjectNode w = byWindow.putObject(k);
      put(w, "touchedChanged", v);
      put(w, "touchedControl", unit.touchedControlByWindow().get(k));
    });
    return node;
  }

  /**
   * A row that enters a primary count: eligible under the primary rule, not excluded by the formation-period rule, and
   * not a large commit (sweeps are counted separately by diff shape).
   */
  private static boolean primary(ExplainRow row) {
    return row.unit().eligible() && !row.formationPeriod() && !row.largeCommit();
  }

  /** A primary-cell row on which the client actually reached a name that changed. */
  private static boolean reachConditioned(ExplainRow row) {
    return primary(row) && !row.unit().reachedChangedNames().isEmpty();
  }

  private static long rowCount(
      ExplainBuilder.Explanation explanation, java.util.function.Predicate<ExplainRow> test) {
    return explanation.rows().stream().filter(test).count();
  }

  private ObjectNode change(ServerChange change) {
    ObjectNode node = mapper.createObjectNode();
    node.put("category", change.category());
    node.put("member", change.member());
    node.put("kind", change.kind().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'));
    node.put("reason", change.reason());
    put(node, "visibilityBefore", change.visibilityBefore());
    put(node, "visibilityAfter", change.visibilityAfter());
    node.put("snapshotOnly", change.snapshotOnly());
    return node;
  }

  private ObjectNode unit(NameChangeUnit unit) {
    ObjectNode node = mapper.createObjectNode();
    node.put("member", unit.member());
    node.put("category", unit.change().category());
    node.put("reason", unit.change().reason());
    put(node, "visibilityBefore", unit.change().visibilityBefore());

    ObjectNode reach = node.putObject("reach");
    reach.put("atHead", unit.reach().atHead());
    put(reach, "atParent", unit.reach().atParent());
    put(reach, "atParentToken", unit.reach().atParentToken());
    reach.put("atParentUnresolved", unit.reach().atParentUnresolved());
    reach.put("disagreement", unit.reach().disagreement());
    put(node, "narrowing", unit.narrowing());

    ArrayNode outcomes = node.putArray("outcomes");
    for (Outcome outcome : unit.outcomes()) {
      ObjectNode entry = mapper.createObjectNode();
      entry.put("window", outcome.window());
      entry.put("touched", outcome.touched());
      put(entry, "side", outcome.side());
      put(entry, "followSha", outcome.followSha());
      put(entry, "followAuthor", outcome.followAuthor());
      put(entry, "timing", outcome.timing());
      entry.put("fixupMessage", outcome.fixupMessage());
      entry.put("tokenOnly", outcome.tokenOnly());
      entry.put("unresolved", outcome.unresolved());
      outcomes.add(entry);
    }
    return node;
  }

  private static boolean outcome(
      NameChangeUnit unit, String window, java.util.function.Predicate<Outcome> test) {
    return unit.outcomes().stream().anyMatch(o -> o.window().equals(window) && test.test(o));
  }

  private static boolean touched(NameChangeUnit unit, String window) {
    return unit.outcomes().stream().anyMatch(o -> o.window().equals(window) && o.touched());
  }

  private static long count(
      ExplainBuilder.Explanation explanation, java.util.function.Predicate<NameChangeUnit> test) {
    return explanation.rows().stream().flatMap(r -> r.units().stream()).filter(test).count();
  }

  private static void put(ObjectNode node, String field, Boolean value) {
    if (value == null) {
      node.putNull(field);
    } else {
      node.put(field, value.booleanValue());
    }
  }

  private static void put(ObjectNode node, String field, String value) {
    if (value == null) {
      node.putNull(field);
    } else {
      node.put(field, value);
    }
  }
}
