package chc.explain;

import chc.changes.AtomicChange;
import chc.changes.AtomicChangeDiffer;
import chc.changes.ClassSnapshot;
import chc.changes.TypeHierarchyIndex;
import chc.explain.ExplainRow.CommitUnit;
import chc.explain.ExplainRow.NameChangeUnit;
import chc.explain.ExplainRow.Outcome;
import chc.explain.ExplainRow.Reach;
import chc.explain.ExplainRow.ServerChange;
import chc.history.FilterContext;
import chc.history.FilterStack;
import chc.history.FilterStackResult;
import chc.history.FirstYearFilter;
import chc.history.GeneratedMessageFilter;
import chc.history.HistoryExtractor;
import chc.history.LargeEntityCountFilter;
import chc.history.MergeCommitFilter;
import chc.history.Transaction;
import chc.propagation.ChangeClassifier;
import chc.propagation.CommitClassification;
import chc.propagation.EdgeBirthFinder;
import chc.structure.PairKey;
import chc.structure.PairMetrics;
import chc.structure.StructuralGraphBuilder;
import chc.structure.UsedApiMember;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.eclipse.jgit.api.errors.GitAPIException;

/**
 * The per-commit dump that one (client, server) edge's hand labelling is read from. It re-uses the
 * scoring pipeline's own path: {@link StructuralGraphBuilder} for the used-API surface,
 * {@link HistoryExtractor} plus {@link FilterStack} for the commit set, {@link AtomicChangeDiffer}
 * for the Chianti decomposition, and {@link ChangeClassifier#classifyCommit} for the existing
 * verdict. It does not re-derive any of these, so a disagreement between this dump and an audit is
 * a real disagreement, not two different implementations of the same idea.
 *
 * <p>Nothing here changes a metric, a scorecard row, or the classifier. The classifier's verdict is
 * carried through as one column so it can be scored against the hand labels. The labels are the
 * ground truth and the instrument is the thing under test, never the reverse.
 */
public final class ExplainBuilder {

  /** The primary windows, fixed in advance: 0 d and 14 d, nothing else. */
  public static final Duration IMMEDIATE = Duration.ZERO;

  public static final Duration DELAYED = Duration.ofDays(14);

  /**
   * The sensitivity windows: reported as a spread beside the primary cells, never as evidence.
   * Only the outcome window varies; reach, exclusions and the base rate stay at 14 d.
   */
  public static final List<Duration> SENSITIVITY_WINDOWS =
      List.of(Duration.ofDays(1), Duration.ofDays(7), Duration.ofDays(30), Duration.ofDays(90));

  /**
   * The base-rate window count: the share of the 10 non-overlapping {@code w}-length windows
   * immediately preceding the server commit in which the client changed at all. Local by
   * construction, never a repo-wide rate.
   */
  static final int BASE_RATE_WINDOWS = 10;

  /** {@code FirstYearFilter}'s cutoff, the earliest instant a surviving commit can have. */
  private static final Duration FIRST_YEAR = Duration.ofDays(365);

  /**
   * Earlier analysis found that message-based fix-up detection on HikariCP was noise, not
   * evidence: all seven flagged follow-ups came after body-only commits. The flag is therefore
   * reported in its own column as well as folded into {@code surprise}, so the labelling can see
   * how much of the surprise cell rests on it.
   */
  private static final Pattern FIXUP =
      Pattern.compile(
          "\\b(fix|fixes|fixed|fixup|hotfix|revert|reverts|typo|oops|missed|forgot|broken"
              + "|follow[- ]?up|correct|corrects|corrected|amend|regression)\\b",
          Pattern.CASE_INSENSITIVE);

  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

  /** One edge's dump, plus the counts a reader needs to judge what is missing from it. */
  public record Explanation(
      String repo,
      String client,
      String server,
      int totalCommits,
      int survivingCommits,
      int serverCommits,
      int largeServerCommits,
      String edgeBirthSha,
      int usedApiSurfaceSize,
      List<ExplainRow> rows) {

    public Explanation {
      rows = List.copyOf(rows);
    }
  }

  /**
   * The per-repository inputs every edge's dump shares: the structural graph and the full history.
   * Built once and passed to {@link #explain(Prepared, String, String)} when many edges of one
   * repository are dumped; {@link #explain(Path, String, String)} builds it for a single edge.
   */
  public record Prepared(
      Path root, List<PairMetrics> graph, TypeHierarchyIndex blobIndex, List<Transaction> all) {}

  public Prepared prepare(Path root) throws IOException, GitAPIException {
    List<PairMetrics> graph = new StructuralGraphBuilder().build(root);
    TypeHierarchyIndex blobIndex = new TypeHierarchyIndex();
    List<Transaction> all = new HistoryExtractor(blobIndex).extract(root);
    return new Prepared(root, graph, blobIndex, all);
  }

  public Explanation explain(Path root, String clientFqn, String serverFqn)
      throws IOException, GitAPIException {
    return explain(prepare(root), clientFqn, serverFqn);
  }

  public Explanation explain(Prepared prepared, String clientFqn, String serverFqn)
      throws IOException, GitAPIException {
    Path root = prepared.root();
    PairMetrics pair =
        prepared.graph().stream()
            .filter(PairMetrics::uses)
            .filter(p -> p.key().equals(new PairKey(clientFqn, serverFqn)))
            .findFirst()
            .orElseThrow(
                () ->
                    new IllegalArgumentException(
                        "No structural edge " + clientFqn + " -> " + serverFqn + " in " + root));

    TypeHierarchyIndex blobIndex = prepared.blobIndex();
    List<Transaction> all = prepared.all();
    Instant anchor = all.isEmpty() ? Instant.EPOCH : all.get(0).commitTime();
    FilterStackResult filterResult = new FilterStack().apply(all, anchor);
    List<Transaction> survivors = filterResult.survivors();

    EdgeBirthFinder.Revision edgeBirth =
        new EdgeBirthFinder()
            .findEdgeBirths(root, all, Map.of(clientFqn, Set.of(simpleName(serverFqn))))
            .getOrDefault(clientFqn, Map.of())
            .get(simpleName(serverFqn));

    // Server commits pass every filter but the 30-entity one: sweeps are counted by diff shape,
    // not dropped silently. They are flagged largeCommit and kept out of the primary cells.
    // Client commits stay the scoring pipeline's survivors.
    FilterContext context = new FilterContext(anchor);
    MergeCommitFilter merge = new MergeCommitFilter();
    FirstYearFilter firstYear = new FirstYearFilter();
    GeneratedMessageFilter generated = new GeneratedMessageFilter();
    LargeEntityCountFilter large = new LargeEntityCountFilter();
    List<Transaction> serverCommits =
        all.stream()
            .filter(t -> t.entities().contains(serverFqn))
            .filter(t -> merge.keep(t, context) && firstYear.keep(t, context) && generated.keep(t, context))
            .toList();
    int largeServerCommits = (int) serverCommits.stream().filter(t -> !large.keep(t, context)).count();
    List<Transaction> clientCommits =
        survivors.stream()
            .filter(t -> t.entities().contains(clientFqn))
            .sorted(Comparator.comparing(Transaction::commitTime))
            .toList();

    AtomicChangeDiffer differ = new AtomicChangeDiffer(blobIndex);
    ChangeClassifier classifier = new ChangeClassifier();

    List<ExplainRow> rows = new ArrayList<>();
    try (RepoReader reader = new RepoReader(root)) {
      ReferenceResolver resolver = new ReferenceResolver(reader);
      List<Tagged> tagged = new ArrayList<>();
      for (Transaction commit : serverCommits) {
        tagged.add(tag(differ, classifier, root, pair, commit));
      }
      // Each name's change time is recorded, so a client edit can be credited to the latest
      // server commit before it only.
      Map<String, NavigableSet<Instant>> nameChangeTimes = new HashMap<>();
      for (Tagged t : tagged) {
        for (ServerChange change : t.changes()) {
          if (change.kind() == ServerChange.Kind.NAME_CHANGE) {
            nameChangeTimes
                .computeIfAbsent(bareName(change.member()), k -> new TreeSet<>())
                .add(t.commit().commitTime());
          }
        }
      }
      for (Tagged t : tagged) {
        Instant at = t.commit().commitTime();
        Function<String, Instant> nextChange =
            name -> {
              NavigableSet<Instant> times = nameChangeTimes.get(name);
              return times == null ? null : times.higher(at);
            };
        rows.add(
            row(
                new Context(reader, resolver, pair, clientCommits, nextChange),
                t,
                anchor,
                edgeBirth,
                !large.keep(t.commit(), context)));
      }
    }

    return new Explanation(
        root.toString(),
        clientFqn,
        serverFqn,
        all.size(),
        survivors.size(),
        serverCommits.size(),
        largeServerCommits,
        edgeBirth == null ? null : edgeBirth.sha(),
        pair.usedApiSurface().size(),
        rows);
  }

  /** One server commit's tagged changes, computed before any row so the look-ahead can see them. */
  private record Tagged(
      Transaction commit,
      CommitClassification classification,
      ClassSnapshot before,
      List<ServerChange> changes) {}

  /** What every row of one edge shares. {@code nextChange} is the cut-off per name. */
  private record Context(
      RepoReader reader,
      ReferenceResolver resolver,
      PairMetrics pair,
      List<Transaction> clientCommits,
      Function<String, Instant> nextChange) {

    String server() {
      return pair.key().server();
    }

    String client() {
      return pair.key().client();
    }
  }

  /**
   * What a client occurrence has to resolve to: a method (with the changed signature's arity), a
   * field or enum constant, a constructor or the type itself, or any of these (the control).
   */
  private record Target(String name, ReferenceResolver.Kind kind, int arity, boolean varargs) {

    static Target of(ServerChange change, String server) {
      String member = change.member();
      String name = bareName(member);
      if (name.equals(simpleName(server))) {
        return new Target(name, ReferenceResolver.Kind.CONSTRUCTOR, -1, false);
      }
      int paren = member.indexOf('(');
      if (paren < 0) {
        return new Target(name, ReferenceResolver.Kind.FIELD, -1, false);
      }
      String params = member.substring(paren + 1, member.lastIndexOf(')')).trim();
      if (params.isEmpty()) {
        return new Target(name, ReferenceResolver.Kind.METHOD, 0, false);
      }
      String[] split = params.split(",");
      String last = split[split.length - 1].trim();
      return new Target(
          name,
          ReferenceResolver.Kind.METHOD,
          split.length,
          last.endsWith("[]") || last.endsWith("..."));
    }

    static Target any(String name) {
      return new Target(name, ReferenceResolver.Kind.ANY, -1, false);
    }

    /** One target for a name several changes share: kept when they agree, widened when not. */
    Target merge(Target other) {
      if (kind != other.kind) {
        return any(name);
      }
      return arity == other.arity && varargs == other.varargs
          ? this
          : new Target(name, kind, -1, false);
    }
  }

  private Tagged tag(
      AtomicChangeDiffer differ,
      ChangeClassifier classifier,
      Path root,
      PairMetrics pair,
      Transaction commit)
      throws IOException {
    List<AtomicChange> changes = differ.diff(root, commit);
    CommitClassification classification = classifier.classifyCommit(commit, changes, pair);
    AtomicChangeDiffer.Snapshots snapshots = AtomicChangeDiffer.snapshotsFor(root, commit);
    String server = pair.key().server();
    ClassSnapshot before = snapshots.oldByFqn().get(server);
    ClassSnapshot after = snapshots.newByFqn().get(server);
    return new Tagged(
        commit,
        classification,
        before,
        new NameChangeTagger(before, after).tag(classification.changes()));
  }

  private ExplainRow row(
      Context ctx,
      Tagged t,
      Instant historyAnchor,
      EdgeBirthFinder.Revision edgeBirth,
      boolean largeCommit)
      throws IOException {
    Transaction commit = t.commit();
    String server = ctx.server();

    // The client commits are FilterStack survivors, which never include the first year. A window
    // inside that year would read as "client inactive" when it was only filtered, so the base rate
    // is estimable from the first-year cutoff onwards, not from the first commit.
    Double baseRate =
        baseRate(commit, ctx.clientCommits(), historyAnchor.plus(FIRST_YEAR));

    List<NameChangeUnit> units = new ArrayList<>();
    for (ServerChange change : t.changes()) {
      if (change.kind() != ServerChange.Kind.NAME_CHANGE) {
        continue;
      }
      Target target = Target.of(change, server);
      boolean removal = isRemoval(change);
      units.add(
          new NameChangeUnit(
              target.name(),
              change,
              reach(ctx, commit, change, target),
              List.of(
                  outcome(ctx, commit, target, removal, IMMEDIATE),
                  outcome(ctx, commit, target, removal, DELAYED),
                  outcome(ctx, commit, target, removal, DELAYED, ctx.nextChange().apply(target.name()), true)),
              narrowing(change, ctx.client(), server)));
    }

    return new ExplainRow(
        commit.sha(),
        DATE.format(commit.commitTime()),
        ctx.reader().authorOf(commit.sha()),
        firstLine(commit.message()),
        commit.changedFiles().size(),
        commit.entities().contains(server),
        t.classification().visibility().name(),
        t.changes(),
        units,
        commitUnit(ctx, commit, t.changes(), units, t.before()),
        baseRate,
        baseRate != null && baseRate > 0.5,
        edgeBirth != null && !commit.commitTime().isAfter(edgeBirth.commitTime()),
        largeCommit);
  }

  /**
   * The split of a narrowing or return re-type: {@code legal} when every existing client stays
   * legal, {@code breaking} otherwise, {@code null} for any other name change. Post hoc and
   * descriptive: the primary definition counts both.
   */
  static String narrowing(ServerChange change, String client, String server) {
    String reason = change.reason();
    if (reason.startsWith("visibility narrowed")) {
      String to = change.visibilityAfter();
      boolean samePackage = packageOf(client).equals(packageOf(server));
      return samePackage && ("package".equals(to) || "protected".equals(to)) ? "legal" : "breaking";
    }
    if (reason.startsWith("return type re-typed")) {
      return reason.startsWith("return type re-typed void to") ? "legal" : "breaking";
    }
    return null;
  }

  /**
   * The pair-by-commit roll-up is the unit of analysis, with the control cell closed on:
   * reached-but-unchanged names of the same server, at the same commit, in the same window.
   *
   * <p>The control set is built from the server's own member inventory at the <b>parent</b> commit:
   * every member the client's source at that revision names, minus every name this commit touched
   * at all (a body edit's name is not "unchanged"). It is {@code null} when the parent snapshot is
   * unavailable, because an absent control is not an empty one.
   */
  private CommitUnit commitUnit(
      Context ctx,
      Transaction commit,
      List<ServerChange> tagged,
      List<NameChangeUnit> units,
      ClassSnapshot parentSnapshot)
      throws IOException {
    // Names excluded from the control are those this commit *name-changed*. A body edit does not
    // change a name — that is the point of the analysis — so a body-edited member stays in the
    // control. Excluding it would strip out exactly the names a co-implementation follow-up
    // touches, lowering the control cell and inflating the lift in the direction the hypothesis
    // predicts.
    //
    // changedNames is the name-change set only. It used to carry every tagged name, body edits
    // and member births included, which is how body-only units reached the label packet; that
    // wider set is touchedNames now.
    Set<String> touchedNames = new TreeSet<>();
    Set<String> changedNames = new TreeSet<>();
    for (ServerChange change : tagged) {
      touchedNames.add(bareName(change.member()));
      if (change.kind() == ServerChange.Kind.NAME_CHANGE) {
        changedNames.add(bareName(change.member()));
      }
    }
    // Reach and eligibility are both restricted to non-private names. A member that was private at
    // the parent cannot have been referenced by another class, so a name-only hit on it (a local
    // variable, a Javadoc word) must not make the row reach-conditioned.
    //
    // A name is removal-only when every one of its non-private name changes is a removal; the
    // removal rule then accepts only the client's removed lines. The per-name units already
    // applied this, and this roll-up now does too.
    Set<String> reachedChanged = new TreeSet<>();
    Set<String> reachedBreaking = new TreeSet<>();
    Map<String, Boolean> removalOnly = new TreeMap<>();
    Map<String, Boolean> removalOnlyBreaking = new TreeMap<>();
    Map<String, Target> targets = new HashMap<>();
    boolean eligible = false;
    boolean eligibleBreaking = false;
    Set<String> effectiveLenient = new TreeSet<>();
    Set<String> effectiveStrict = new TreeSet<>();
    boolean effectiveUnknown = false;
    for (NameChangeUnit unit : units) {
      if (!isNonPrivate(unit.change())) {
        continue;
      }
      eligible = true;
      boolean breaking = !"legal".equals(unit.narrowing());
      eligibleBreaking |= breaking;
      removalOnly.merge(unit.member(), isRemoval(unit.change()), Boolean::logicalAnd);
      targets.merge(unit.member(), Target.of(unit.change(), ctx.server()), Target::merge);
      if (Boolean.TRUE.equals(unit.reach().atParent())) {
        reachedChanged.add(unit.member());
        Effective e = effective(ctx, commit, unit, Target.of(unit.change(), ctx.server()));
        if (e.lenient()) {
          effectiveLenient.add(unit.member());
        }
        if (e.strict()) {
          effectiveStrict.add(unit.member());
        }
        effectiveUnknown |= e.unknown();
        if (breaking) {
          reachedBreaking.add(unit.member());
          removalOnlyBreaking.merge(unit.member(), isRemoval(unit.change()), Boolean::logicalAnd);
        }
      }
    }
    Map<String, Boolean> reachedRule = new TreeMap<>();
    reachedChanged.forEach(name -> reachedRule.put(name, removalOnly.get(name)));

    Set<String> control = controlNames(ctx, commit, parentSnapshot, changedNames);
    Map<String, Boolean> controlRule = new TreeMap<>();
    if (control != null) {
      control.forEach(name -> controlRule.put(name, false));
    }
    Function<String, Target> changedTarget = targets::get;
    Function<String, Target> controlTarget = Target::any;

    return new CommitUnit(
        eligible,
        List.copyOf(changedNames),
        List.copyOf(touchedNames),
        List.copyOf(reachedChanged),
        control == null ? List.of() : List.copyOf(control),
        touchedAny(ctx, commit, reachedRule, changedTarget, IMMEDIATE, false),
        touchedAny(ctx, commit, reachedRule, changedTarget, DELAYED, false),
        control == null ? null : touchedAny(ctx, commit, controlRule, controlTarget, IMMEDIATE, false),
        control == null ? null : touchedAny(ctx, commit, controlRule, controlTarget, DELAYED, false),
        touchedAny(ctx, commit, reachedRule, changedTarget, DELAYED, true),
        eligibleBreaking,
        List.copyOf(reachedBreaking),
        touchedAny(ctx, commit, removalOnlyBreaking, changedTarget, DELAYED, false),
        bySensitivityWindow(ctx, commit, reachedRule, changedTarget),
        control == null ? Map.of() : bySensitivityWindow(ctx, commit, controlRule, controlTarget),
        List.copyOf(effectiveLenient),
        List.copyOf(effectiveStrict),
        effectiveUnknown,
        touchedAny(ctx, commit, restrict(reachedRule, effectiveLenient), changedTarget, DELAYED, false),
        touchedAny(ctx, commit, restrict(reachedRule, effectiveStrict), changedTarget, DELAYED, false));
  }

  private static Map<String, Boolean> restrict(Map<String, Boolean> rule, Set<String> keep) {
    Map<String, Boolean> out = new TreeMap<>();
    rule.forEach((k, v) -> {
      if (keep.contains(k)) {
        out.put(k, v);
      }
    });
    return out;
  }

  /** Whether a reached name change still breaks this client. */
  private record Effective(boolean lenient, boolean strict, boolean unknown) {}

  private Effective effective(Context ctx, Transaction commit, NameChangeUnit unit, Target target)
      throws IOException {
    ServerChange change = unit.change();
    if ("CM".equals(change.category())) {
      return new Effective(true, true, false); // narrowing or return re-type: the signature stays
    }
    String parent = ctx.reader().parentOf(commit.sha());
    ReferenceResolver.Survivors after =
        ctx.resolver().survivors(commit.sha(), ctx.server(), target.name());
    if (after == null) {
      return new Effective(true, true, "DC".equals(change.category()) ? false : true);
    }
    if (target.kind() == ReferenceResolver.Kind.FIELD) {
      return new Effective(!after.field(), !after.field(), false);
    }
    String clientPath = parent == null ? null : ctx.reader().pathOf(parent, ctx.client());
    List<Integer> sites =
        ctx.resolver().siteArities(parent, clientPath, ctx.server(), target.name(), target.kind());
    if (sites.isEmpty()) {
      return new Effective(true, true, true);
    }
    ReferenceResolver.Survivors before = ctx.resolver().survivors(parent, ctx.server(), target.name());
    Set<String> strictSet = new TreeSet<>(after.callables());
    strictSet.retainAll(before == null ? Set.of() : before.callables());
    return new Effective(
        !covered(sites, after.callables()), !covered(sites, strictSet), false);
  }

  private static boolean covered(List<Integer> sites, Set<String> callables) {
    for (int site : sites) {
      if (site == ReferenceResolver.NO_IMPLICIT_CALL) {
        continue;
      }
      boolean fits = false;
      for (String sig : callables) {
        String[] parts = sig.split("\\|", -1);
        int n = Integer.parseInt(parts[0]);
        boolean varargs = Boolean.parseBoolean(parts[1]);
        if (site == ReferenceResolver.UNKNOWN_ARITY || n == site || (varargs && site >= n - 1)) {
          fits = true;
          break;
        }
      }
      if (!fits) {
        return false;
      }
    }
    return true;
  }

  /** {@link #touchedAny} at each sensitivity window, keyed "1d", "7d", "30d", "90d". */
  private Map<String, Boolean> bySensitivityWindow(
      Context ctx, Transaction commit, Map<String, Boolean> rule, Function<String, Target> targets)
      throws IOException {
    Map<String, Boolean> out = new LinkedHashMap<>();
    for (Duration window : SENSITIVITY_WINDOWS) {
      out.put(window.toDays() + "d", touchedAny(ctx, commit, rule, targets, window, false));
    }
    return Collections.unmodifiableMap(out);
  }

  /**
   * Members of the server that the client named at the parent commit and that this commit left
   * alone. {@code null} when the server's parent snapshot or the client's parent source is missing.
   */
  private Set<String> controlNames(
      Context ctx, Transaction commit, ClassSnapshot parentSnapshot, Set<String> changedNames)
      throws IOException {
    String parent = ctx.reader().parentOf(commit.sha());
    if (parentSnapshot == null || parent == null) {
      return null;
    }
    String clientPath = ctx.reader().pathOf(parent, ctx.client());
    if (clientPath == null || ctx.reader().read(parent, clientPath) == null) {
      return null;
    }
    // Private members are left out: the client cannot reference them, so a hit on one is always a
    // name collision (for example, HikariPool's own LOGGER against PoolEntry's).
    Set<String> candidates = new TreeSet<>();
    parentSnapshot.members().forEach(
        (signature, declaration) -> {
          if (!declaration.isPrivate()) {
            candidates.add(signature.name());
          }
        });
    parentSnapshot.fields().forEach(
        (name, field) -> {
          if (!field.isPrivate()) {
            candidates.add(name);
          }
        });
    candidates.addAll(parentSnapshot.enumConstants());
    // A constructor's signature name is the type's simple name, which every client that declares a
    // field of that type "reaches". Left in, it saturates the control on any server with an
    // explicit constructor and makes the contrast uninformative rather than merely hard.
    candidates.remove(simpleName(ctx.server()));
    candidates.removeAll(changedNames);
    Set<String> reached = new TreeSet<>();
    for (String candidate : candidates) {
      // Type-resolved like the changed names (the removal rule applies to the control as well).
      if (hits(ctx, parent, clientPath, Target.any(candidate)).reached()) {
        reached.add(candidate);
      }
    }
    return reached;
  }

  private static ReferenceResolver.Hits hits(Context ctx, String sha, String path, Target target)
      throws IOException {
    return ctx.resolver()
        .hits(sha, path, ctx.server(), target.name(), target.kind(), target.arity(), target.varargs());
  }

  /**
   * Whether the client's follow-up diff within {@code window} touches any of the names, each judged
   * under its own removal-rule flag (a removal-only name counts on removed lines only).
   */
  private Boolean touchedAny(
      Context ctx,
      Transaction serverCommit,
      Map<String, Boolean> removalOnlyByName,
      Function<String, Target> targets,
      Duration window,
      boolean latestPrior)
      throws IOException {
    if (removalOnlyByName.isEmpty()) {
      return null;
    }
    for (Map.Entry<String, Boolean> name : removalOnlyByName.entrySet()) {
      Instant cutoff = latestPrior ? ctx.nextChange().apply(name.getKey()) : null;
      Target target = targets.apply(name.getKey());
      if (target == null) {
        target = Target.any(name.getKey());
      }
      if (outcome(ctx, serverCommit, target, name.getValue(), window, latestPrior ? cutoff : null, latestPrior)
          .touched()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Reach at the parent commit, beside reach at HEAD, which is what the current instrument uses.
   * {@code atParent} is a name-only match against the client's source at the parent. The
   * disagreement between the two columns is an instrument error that must be counted rather than
   * assumed away.
   */
  private Reach reach(Context ctx, Transaction commit, ServerChange change, Target target)
      throws IOException {
    boolean atHead = reachedAtHead(ctx.pair(), change, target.name());
    String parent = ctx.reader().parentOf(commit.sha());
    Boolean atParent = null;
    Boolean token = null;
    boolean unresolved = false;
    if (parent != null) {
      String path = ctx.reader().pathOf(parent, ctx.client());
      if (path != null && ctx.reader().read(parent, path) != null) {
        ReferenceResolver.Hits hits = hits(ctx, parent, path, target);
        atParent = hits.reached();
        token = !hits.token().isEmpty();
        unresolved = hits.onlyUnresolved();
      }
    }
    return new Reach(atHead, atParent, atParent != null && atParent != atHead, token, unresolved);
  }

  private boolean reachedAtHead(PairMetrics pair, ServerChange change, String member) {
    String server = pair.key().server();
    for (UsedApiMember used : pair.usedApiSurface()) {
      boolean hit =
          switch (used) {
            case UsedApiMember.MethodLevel m ->
                m.serverFqn().equals(server) && m.methodName().equals(member);
            case UsedApiMember.FieldLevel f ->
                f.serverFqn().equals(server) && f.fieldName().equals(member);
            case UsedApiMember.TypeLevel t ->
                t.serverFqn().equals(server) && member.equals(simpleName(server));
          };
      if (hit) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether the client's follow-up diff touches {@code member} within {@code window}, and at what
   * coordination cost. The first client commit in the window whose own diff touches the name wins;
   * an empty window, or a window whose client commits never name the member, is a clean negative.
   */
  private Outcome outcome(
      Context ctx, Transaction serverCommit, Target target, boolean removalOnly, Duration window)
      throws IOException {
    return outcome(ctx, serverCommit, target, removalOnly, window, null, false);
  }

  /**
   * {@code latestPrior} labels the latest-prior window; {@code cutoff} (exclusive) ends it early at
   * the next server commit that name-changes the same name, and is {@code null} when there is none.
   */
  private Outcome outcome(
      Context ctx,
      Transaction serverCommit,
      Target target,
      boolean removalOnly,
      Duration window,
      Instant cutoff,
      boolean latestPrior)
      throws IOException {
    String label = (window.isZero() ? "0d" : window.toDays() + "d") + (latestPrior ? "-latestPrior" : "");
    Instant start = serverCommit.commitTime();
    Instant end = start.plus(window);
    boolean tokenSeen = false;
    for (Transaction client : ctx.clientCommits()) {
      boolean sameCommit = client.sha().equals(serverCommit.sha());
      boolean inWindow =
          window.isZero()
              ? sameCommit
              : !client.commitTime().isBefore(start) && !client.commitTime().isAfter(end);
      if (!inWindow || (cutoff != null && !client.commitTime().isBefore(cutoff))) {
        continue;
      }
      RepoReader.LineDiff diff = ctx.reader().diffFor(client.sha(), ctx.client());
      if (diff == null) {
        continue;
      }
      ReferenceResolver.Hits before = hits(ctx, diff.parentSha(), diff.oldPath(), target);
      ReferenceResolver.Hits after = hits(ctx, client.sha(), diff.newPath(), target);
      boolean removed = intersects(diff.removedLines(), before.resolved());
      boolean added = intersects(diff.addedLines(), after.resolved());
      boolean removedToken = intersects(diff.removedLines(), before.token());
      boolean addedToken = intersects(diff.addedLines(), after.token());
      boolean tokenTouch = removalOnly ? removedToken : removedToken || addedToken;
      // Removal rule: for a removal the old name is evidence only on the client's removed lines. A
      // +-side-only hit after a removal is the client introducing its own token of that name, not
      // following the change. A narrowing or a re-type edits the call site, so either side counts.
      if ((removalOnly && !removed) || (!removed && !added)) {
        tokenSeen |= tokenTouch;
        continue;
      }
      boolean onServer =
          intersects(diff.removedLines(), before.server())
              || (!removalOnly && intersects(diff.addedLines(), after.server()));
      String author = ctx.reader().authorOf(client.sha());
      boolean sameAuthor =
          author != null && author.equals(ctx.reader().authorOf(serverCommit.sha()));
      boolean fixup = FIXUP.matcher(client.message()).find();
      return new Outcome(
          label,
          true,
          removed && added ? "both" : removed ? "-" : "+",
          client.sha(),
          author,
          timing(sameCommit, sameAuthor, fixup),
          fixup,
          false,
          !onServer);
    }
    return new Outcome(label, false, null, null, null, null, false, tokenSeen, false);
  }

  private static boolean intersects(Collection<Integer> lines, Set<Integer> hits) {
    if (hits.isEmpty()) {
      return false;
    }
    for (Integer line : lines) {
      if (hits.contains(line)) {
        return true;
      }
    }
    return false;
  }

  /**
   * The three-way split, kept three ways: folding {@code deferred} into {@code surprise} would
   * erase the distinction between a context switch and a coordination failure, which is the whole
   * point of the cost argument.
   */
  private static String timing(boolean sameCommit, boolean sameAuthor, boolean fixup) {
    // Same commit first: a change cannot be a surprised reaction to itself, and for the 0 d window
    // the "client commit" is the server commit, so its message is the server's. Letting the fix-up
    // regex fire there would empty the planned cell into surprise on exactly the commits where the
    // timing split matters. A fix-up message can only promote a follow-up that actually followed.
    if (sameCommit) {
      return "planned";
    }
    if (fixup) {
      return "surprise";
    }
    return sameAuthor ? "deferred" : "surprise";
  }

  /**
   * The client's local pre-window activity: the share of the {@value #BASE_RATE_WINDOWS}
   * non-overlapping 14-day windows immediately preceding the server commit in which the client
   * changed at all. {@code null} when the history does not reach back far enough for the share to
   * be estimable. Reporting 0.1 for a window that mostly predates the repo would be an artefact, so
   * every count ships with a base rate that is actually measured.
   */
  private Double baseRate(
      Transaction serverCommit, List<Transaction> clientCommits, Instant historyAnchor) {
    Instant end = serverCommit.commitTime();
    Instant earliest = end.minus(DELAYED.multipliedBy(BASE_RATE_WINDOWS));
    if (earliest.isBefore(historyAnchor)) {
      return null;
    }
    int active = 0;
    for (int i = 0; i < BASE_RATE_WINDOWS; i++) {
      Instant windowEnd = end.minus(DELAYED.multipliedBy(i));
      Instant windowStart = end.minus(DELAYED.multipliedBy(i + 1));
      for (Transaction client : clientCommits) {
        Instant when = client.commitTime();
        if (!when.isBefore(windowStart) && when.isBefore(windowEnd)) {
          active++;
          break;
        }
      }
    }
    return (double) active / BASE_RATE_WINDOWS;
  }

  /**
   * Whether the change is a removal, for which the removal rule accepts only the diff's removed
   * side. Narrowings and re-types edit the call site itself, so either side is evidence.
   */
  private static boolean isRemoval(ServerChange change) {
    return change.category().startsWith("D");
  }

  /**
   * Eligibility by visibility: the member was not private at the parent. An unknown visibility (a
   * removed type, a member missing from the parent snapshot) is not evidence of privacy, so it
   * stays eligible, and is visible as {@code visibilityBefore: null} in the change row.
   */
  private static boolean isNonPrivate(ServerChange change) {
    return !"private".equals(change.visibilityBefore());
  }

  /** {@code close(java.sql.Connection)} to {@code close} — the token a diff can be searched for. */
  private static String bareName(String member) {
    int paren = member.indexOf('(');
    return paren < 0 ? member : member.substring(0, paren);
  }

  private static String firstLine(String message) {
    int newline = message.indexOf('\n');
    return (newline < 0 ? message : message.substring(0, newline)).trim();
  }

  private static String packageOf(String fqn) {
    int lastDot = fqn.lastIndexOf('.');
    return lastDot < 0 ? "" : fqn.substring(0, lastDot);
  }

  private static String simpleName(String fqn) {
    int lastDot = fqn.lastIndexOf('.');
    return lastDot < 0 ? fqn : fqn.substring(lastDot + 1);
  }
}
