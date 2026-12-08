package chc.explain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One server commit, as the explain dump must report it. The column list is fixed, and a row
 * carries the name-change set with visibility, reach at the <em>parent</em> commit, whether the
 * client's follow-up diff touches the name, planned/deferred/surprise, the client's local
 * pre-window activity, and the formation-period flag.
 *
 * <p>{@code largeCommit} marks a server commit over the scoring pipeline's 30-entity threshold.
 * Such commits are kept and flagged rather than filtered silently, so sweeps are counted by diff
 * shape. {@code chc audit} still drops them.
 *
 * <p>Co-change is deliberately <em>not</em> an outcome column. "The client also changed" is the
 * quantity that does not measure propagation; what is measured is whether the client's diff
 * touches the name that changed.
 *
 * <p>{@code classifierVerdict} is the existing {@code chc.propagation.ChangeClassifier} verdict for
 * this commit, carried unchanged so the instrument can be scored against the hand labels. It does
 * not act on it.
 */
public record ExplainRow(
    String sha,
    String date,
    String author,
    String message,
    int changedFileCount,
    boolean serverFileTouched,
    String classifierVerdict,
    List<ServerChange> serverChanges,
    List<NameChangeUnit> units,
    CommitUnit unit,
    Double baseRate,
    boolean formationPeriod,
    boolean beforeEdgeBirth,
    boolean largeCommit) {

  public ExplainRow {
    serverChanges = List.copyOf(serverChanges);
    units = List.copyOf(units);
  }

  /**
   * The pair-by-commit roll-up, the unit of analysis for the primary count. The per-name
   * {@link #units} beneath it are the raw material a labeller reads; this is the row that enters a
   * table.
   *
   * <p>{@code touchedChanged} against {@code touchedControl} is the contrast:
   * the same client, the same commit and the same window, asked whether its follow-up diff
   * touches <em>the name that changed</em> versus <em>a name of the same server it also reached and
   * that did not change in that commit</em>. The out-of-reach cell is not the control: it is empty
   * by the definition of {@code touched}, and a definition is not a contrast.
   *
   * <p>{@code eligible} is the denominator of the primary count: the commit carries at least one
   * <b>non-private</b> name change. A narrowing to private still counts as a name change (it breaks
   * the client); a change to a member that was already private cannot have been reached and is
   * excluded.
   *
   * <p>{@code changedNames} is the name-change set only; {@code touchedNames} is every name the
   * commit tagged at all, body edits and member births included. {@code reachedChangedNames} is
   * the non-private name changes the client named at the parent. All three are sorted.
   *
   * <p>Post-hoc sensitivity columns are reported beside the primary cells, never instead.
   * {@code touchedChanged14dLatestPrior} credits a client edit only to the latest server commit
   * before it that name-changed that name. The {@code Breaking} columns leave out
   * {@code narrowing: legal} changes, which keep every client legal.
   */
  public record CommitUnit(
      boolean eligible,
      List<String> changedNames,
      List<String> touchedNames,
      List<String> reachedChangedNames,
      List<String> controlNames,
      Boolean touchedChanged0d,
      Boolean touchedChanged14d,
      Boolean touchedControl0d,
      Boolean touchedControl14d,
      Boolean touchedChanged14dLatestPrior,
      boolean eligibleBreaking,
      List<String> reachedChangedBreakingNames,
      Boolean touchedChangedBreaking14d,
      Map<String, Boolean> touchedChangedByWindow,
      Map<String, Boolean> touchedControlByWindow,
      List<String> reachedEffectiveLenient,
      List<String> reachedEffectiveStrict,
      boolean effectiveUnknown,
      Boolean touchedEffectiveLenient14d,
      Boolean touchedEffectiveStrict14d) {

    public CommitUnit {
      touchedChangedByWindow = Collections.unmodifiableMap(new LinkedHashMap<>(touchedChangedByWindow));
      touchedControlByWindow = Collections.unmodifiableMap(new LinkedHashMap<>(touchedControlByWindow));
      reachedEffectiveLenient = List.copyOf(reachedEffectiveLenient);
      reachedEffectiveStrict = List.copyOf(reachedEffectiveStrict);
      changedNames = List.copyOf(changedNames);
      touchedNames = List.copyOf(touchedNames);
      reachedChangedNames = List.copyOf(reachedChangedNames);
      controlNames = List.copyOf(controlNames);
      reachedChangedBreakingNames = List.copyOf(reachedChangedBreakingNames);
    }
  }

  /**
   * One atomic change on the server, tagged against the definition of a name change: a
   * change that removes, renames, re-types, or <em>narrows</em> the visibility of a member or of
   * the type itself. Body edits, visibility <em>widening</em>, and modifier changes that keep the
   * client legal ({@code final}/{@code synchronized}/{@code static}) are not name changes;
   * additions are member births.
   *
   * <p>{@code snapshotOnly} marks a name change the Chianti atomic-change set does not emit at all
   * — a field or method whose visibility narrowed with no other edit. Those are found by comparing
   * the two revisions' {@code ClassSnapshot}s directly. They are counted, not silently added to the
   * classifier; any change to the classifier would be judged against the hand labels.
   */
  public record ServerChange(
      String category,
      String member,
      Kind kind,
      String reason,
      String visibilityBefore,
      String visibilityAfter,
      boolean snapshotOnly) {

    public enum Kind {
      NAME_CHANGE,
      MEMBER_BIRTH,
      BODY
    }
  }

  /**
   * Reach of one changed member. {@code atParent} is the primary definition: a client is in reach
   * if it referenced the member at the <em>parent</em> commit, never at HEAD. {@code atHead} is
   * what the current instrument uses ({@code PairMetrics#usedApiSurface}, symbol-resolved at HEAD);
   * the disagreement between the two is an instrument <em>error</em> to be counted, which is why
   * both are emitted side by side.
   *
   * <p>{@code atParent} is type-resolved (see {@link ReferenceResolver}): an occurrence counts when
   * its receiver resolves to the server, or cannot be resolved ({@code atParentUnresolved} then
   * says reach rests on unresolved occurrences only). {@code atParentToken} is the name-only match
   * from before type resolution, kept for the error inventory: token true and resolved false is a
   * token-only match.
   */
  public record Reach(
      boolean atHead,
      Boolean atParent,
      boolean disagreement,
      Boolean atParentToken,
      boolean atParentUnresolved) {}

  /**
   * Whether the client's follow-up diff touches the changed name, within one window, and at what
   * coordination cost. {@code timing} is the three-way split of the timing model: {@code planned}
   * (same commit, same author, cost about zero), {@code deferred} (later commit, same author, a
   * context switch), {@code surprise} (later commit, different author, or a fix-up commit — the
   * coordination cost the label is meant to measure).
   *
   * <p>{@code side} says whether the name appeared on the diff's removed lines, its added lines, or
   * both: a removal is expected on {@code -}, a rename on either, a re-type on either. The match is
   * type-resolved. {@code tokenOnly} marks a window the name-only token match would have called
   * touched and resolution does not; {@code unresolved} marks a touch that rests on unresolved
   * occurrences only. Both feed the error inventory.
   *
   * <p>Window {@code 14d-latestPrior} is the latest-prior sensitivity: the 14 d window, cut short at
   * the next server commit that name-changes the same name.
   */
  public record Outcome(
      String window,
      boolean touched,
      String side,
      String followSha,
      String followAuthor,
      String timing,
      boolean fixupMessage,
      boolean tokenOnly,
      boolean unresolved) {}

  /**
   * The unit of analysis: one (changed name, client) pair at one server commit, not the commit and
   * not the class pair.
   *
   * <p>{@code narrowing} is the visibility-narrowing split, {@code null} unless the change is a
   * visibility narrowing or a return re-type: {@code legal} when every existing client stays legal
   * (narrowed to package or protected with the client in the server's package; {@code void}
   * re-typed to a value), else {@code breaking}. The primary definition counts both.
   */
  public record NameChangeUnit(
      String member, ServerChange change, Reach reach, List<Outcome> outcomes, String narrowing) {

    public NameChangeUnit {
      outcomes = List.copyOf(outcomes);
    }
  }
}
