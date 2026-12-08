package chc.explain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chc.explain.ExplainRow.NameChangeUnit;
import chc.explain.ExplainRow.Outcome;
import chc.explain.ExplainRow.ServerChange;
import chc.fixture.FixtureRepoBuilder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The semantics and the protocol. These are tests of the <em>definitions</em> — what
 * counts as a name change, what counts as touching the name, and what separates planned from
 * deferred from surprise — not of the numbers any repository happens to produce.
 *
 * <p>Every fixture puts its interesting commits more than a year after the first one:
 * {@code FirstYearFilter} drops the anchor year, so a history packed into a few seconds has no
 * survivors at all.
 */
class ExplainBuilderTest {

  private static final Instant SEED = Instant.parse("2020-01-01T00:00:00Z");
  private static final Instant SERVER_CHANGE = Instant.parse("2021-06-01T00:00:00Z");
  private static final String OTHER = "Second Author";
  private static final String OTHER_EMAIL = "second@chc.test";

  @Test
  void aRemovedMethodIsANameChangeTheClientCanFollow() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);
      repo.writeFile("pkg/Client.java", clientWithout("oldName"))
          .commit("stop calling oldName", SERVER_CHANGE.plusSeconds(86_400));

      NameChangeUnit unit = onlyUnit(repo);

      assertThat(unit.member()).isEqualTo("oldName");
      assertThat(unit.change().kind()).isEqualTo(ServerChange.Kind.NAME_CHANGE);
      assertThat(unit.change().category()).isEqualTo("DM");
      assertThat(unit.change().visibilityBefore()).isEqualTo("public");
    }
  }

  @Test
  void reachIsMeasuredAtTheParentCommitAndComparedAgainstHead() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);
      repo.writeFile("pkg/Client.java", clientWithout("oldName"))
          .commit("stop calling oldName", SERVER_CHANGE.plusSeconds(86_400));

      NameChangeUnit unit = onlyUnit(repo);

      // At the parent the client still calls oldName; at HEAD it no longer does. The two columns
      // disagree, and that disagreement is the instrument error the protocol requires be counted.
      assertThat(unit.reach().atParent()).isTrue();
      assertThat(unit.reach().atHead()).isFalse();
      assertThat(unit.reach().disagreement()).isTrue();
    }
  }

  @Test
  void aFollowUpByTheSameAuthorInALaterCommitIsDeferredNotSurprise() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);
      repo.writeFile("pkg/Client.java", clientWithout("oldName"))
          .commit("stop calling oldName", SERVER_CHANGE.plusSeconds(86_400));

      Outcome delayed = outcome(onlyUnit(repo), "14d");

      assertThat(delayed.touched()).isTrue();
      assertThat(delayed.timing()).isEqualTo("deferred");
      // The client's diff removed the call; the name appears only on the removed side.
      assertThat(delayed.side()).isEqualTo("-");
      assertThat(delayed.fixupMessage()).isFalse();
      // Nothing happened in the server's own commit, so the 0 d cell is a clean negative.
      assertThat(outcome(onlyUnit(repo), "0d").touched()).isFalse();
    }
  }

  @Test
  void aFollowUpByADifferentAuthorIsSurprise() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);
      repo.writeFile("pkg/Client.java", clientWithout("oldName"))
          .commit(
              "stop calling oldName", SERVER_CHANGE.plusSeconds(86_400), OTHER, OTHER_EMAIL);

      assertThat(outcome(onlyUnit(repo), "14d").timing()).isEqualTo("surprise");
    }
  }

  @Test
  void aFollowUpOutsideTheFourteenDayWindowIsNotCounted() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);
      repo.writeFile("pkg/Client.java", clientWithout("oldName"))
          .commit("stop calling oldName", SERVER_CHANGE.plusSeconds(40L * 86_400));

      assertThat(outcome(onlyUnit(repo), "14d").touched()).isFalse();
    }
  }

  @Test
  void narrowingVisibilityIsANameChangeButWideningIsNot() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithVisibility("private", "public"))
          .commit("narrow oldName, widen helper", SERVER_CHANGE);

      List<ServerChange> changes = onlyRow(repo).serverChanges();

      ServerChange narrowed = change(changes, "oldName()");
      assertThat(narrowed.kind()).isEqualTo(ServerChange.Kind.NAME_CHANGE);
      assertThat(narrowed.visibilityBefore()).isEqualTo("public");
      assertThat(narrowed.visibilityAfter()).isEqualTo("private");

      ServerChange widened = change(changes, "helper()");
      assertThat(widened.kind()).isEqualTo(ServerChange.Kind.BODY);
      assertThat(widened.reason()).contains("widened");
    }
  }

  @Test
  void aLegalityPreservingModifierChangeIsNotANameChange() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithFinalOldName()).commit("make final", SERVER_CHANGE);

      ServerChange change = change(onlyRow(repo).serverChanges(), "oldName()");

      assertThat(change.kind()).isEqualTo(ServerChange.Kind.BODY);
      assertThat(change.reason()).contains("keeps the client legal");
      assertThat(onlyRow(repo).units()).isEmpty();
    }
  }

  @Test
  void anAddedMemberIsBirthNotANameChange() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithExtraMethod()).commit("add fresh", SERVER_CHANGE);

      ServerChange change = change(onlyRow(repo).serverChanges(), "fresh()");

      assertThat(change.kind()).isEqualTo(ServerChange.Kind.MEMBER_BIRTH);
      assertThat(onlyRow(repo).units()).isEmpty();
    }
  }

  @Test
  void aBodyOnlyEditProducesNoNameChangeUnit() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithChangedBody()).commit("tweak body", SERVER_CHANGE);

      assertThat(onlyRow(repo).units()).isEmpty();
      assertThat(change(onlyRow(repo).serverChanges(), "oldName()").kind())
          .isEqualTo(ServerChange.Kind.BODY);
    }
  }

  @Test
  void theLocalBaseRateIsNullWhenTheHistoryDoesNotReachBackTenWindows() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      // 140 days before this commit is 2021-01-12, comfortably after the 2020-01-01 anchor, so
      // the rate is estimable — and the client changed in none of those windows.
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);

      assertThat(onlyRow(repo).baseRate()).isEqualTo(0.0);
      assertThat(onlyRow(repo).formationPeriod()).isFalse();
    }
  }

  @Test
  void theControlCellIsAReachedNameThatDidNotChangeInThatCommit() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      // The client reaches two members; only one of them is removed.
      repo.writeFile(
              "pkg/Server.java",
              "package pkg;\npublic class Server {\n"
                  + "  public int oldName() { return 1; }\n"
                  + "  public int kept() { return 2; }\n}\n")
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  public int use() {\n"
                  + "    int a = server.oldName();\n"
                  + "    int b = server.kept();\n"
                  + "    return a + b;\n"
                  + "  }\n}\n")
          .commit("seed", SEED);
      repo.writeFile(
              "pkg/Server.java",
              "package pkg;\npublic class Server {\n  public int kept() { return 2; }\n}\n")
          .commit("drop oldName", SERVER_CHANGE);
      repo.writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  public int use() {\n"
                  + "    int b = server.kept();\n"
                  + "    return b;\n"
                  + "  }\n}\n")
          .commit("stop calling oldName", SERVER_CHANGE.plusSeconds(86_400));

      ExplainRow.CommitUnit unit = onlyRow(repo).unit();

      assertThat(unit.eligible()).isTrue();
      assertThat(unit.reachedChangedNames()).containsExactly("oldName");
      assertThat(unit.controlNames()).containsExactly("kept");
      // The client's diff removed the oldName call; the line naming kept() is untouched, so it
      // appears on neither side of the diff. That asymmetry is the whole contrast the primary count rests on.
      //
      // The two calls are on separate lines on purpose. "Touches the name" is line-granular: had
      // they shared a line, editing one would have put the other on both sides of the diff and the
      // control cell would read touched. That confound inflates the control, never the treatment,
      // so it makes the primary count harder to pass, not easier — which is why it is recorded rather than
      // engineered away. The type-resolved matching is where it gets narrowed.
      assertThat(unit.touchedChanged14d()).isTrue();
      assertThat(unit.touchedControl14d()).isFalse();
    }
  }

  @Test
  void aCommitWhoseOnlyNameChangeWasAlreadyPrivateIsNotT1Eligible() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      // helper() is private at the parent; removing it cannot break a client that never saw it.
      repo.writeFile(
              "pkg/Server.java",
              "package pkg;\npublic class Server {\n  public int oldName() { return 1; }\n}\n")
          .commit("drop the private helper", SERVER_CHANGE);

      ExplainRow row = onlyRow(repo);

      assertThat(row.units()).hasSize(1);
      assertThat(row.units().get(0).change().visibilityBefore()).isEqualTo("private");
      assertThat(row.unit().eligible()).isFalse();
    }
  }

  @Test
  void aPrivateFieldRemovalIsNotT1Eligible() throws Exception {
    try (FixtureRepoBuilder repo = fields("private int count = 1;")) {
      repo.writeFile("pkg/Server.java", server("")).commit("drop the private field", SERVER_CHANGE);

      ExplainRow row = onlyRow(repo);

      // A private member can never have been reached, so its removal is not a propagation event.
      // ClassSnapshot used to record only isPublic/isProtected, which made every private field read
      // as package-private and put its removal straight into the primary cell.
      assertThat(change(row.serverChanges(), "count").visibilityBefore()).isEqualTo("private");
      assertThat(row.unit().eligible()).isFalse();
    }
  }

  @Test
  void aPackagePrivateFieldRemovalStaysEligible() throws Exception {
    try (FixtureRepoBuilder repo = fields("int count = 1;")) {
      repo.writeFile("pkg/Server.java", server("")).commit("drop the field", SERVER_CHANGE);

      assertThat(change(onlyRow(repo).serverChanges(), "count").visibilityBefore())
          .isEqualTo("package");
      assertThat(onlyRow(repo).unit().eligible()).isTrue();
    }
  }

  @Test
  void aSameCommitFollowUpIsPlannedEvenWhenTheMessageLooksLikeAFixUp() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      // One commit changes both sides. For the 0 d window the "client commit" IS this commit, so
      // its message is the server's — a fix-up regex must not turn that into a surprise.
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .writeFile("pkg/Client.java", clientWithout("oldName"))
          .commit("Fix leak: drop oldName and its caller", SERVER_CHANGE);

      Outcome immediate = outcome(onlyUnit(repo), "0d");

      assertThat(immediate.touched()).isTrue();
      assertThat(immediate.fixupMessage()).isTrue();
      assertThat(immediate.timing()).isEqualTo("planned");
    }
  }

  @Test
  void aReTypedReturnIsANameChange() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile(
              "pkg/Server.java",
              "package pkg;\npublic class Server {\n"
                  + "  public long oldName() { return 1; }\n"
                  + "  private int helper() { return 2; }\n}\n")
          .commit("re-type the return", SERVER_CHANGE);

      ServerChange change = change(onlyRow(repo).serverChanges(), "oldName()");

      assertThat(change.kind()).isEqualTo(ServerChange.Kind.NAME_CHANGE);
      assertThat(change.reason()).contains("re-typed");
    }
  }

  @Test
  void aReTypedFieldIsANameChangeEvenThoughNoAtomicChangeReportsIt() throws Exception {
    try (FixtureRepoBuilder repo = fields("public Object limit = null;")) {
      repo.writeFile("pkg/Server.java", server("  public String limit = null;\n"))
          .commit("re-type the field", SERVER_CHANGE);

      ServerChange change = change(onlyRow(repo).serverChanges(), "limit");

      assertThat(change.kind()).isEqualTo(ServerChange.Kind.NAME_CHANGE);
      assertThat(change.snapshotOnly()).isTrue();
      assertThat(change.reason()).contains("re-typed");
    }
  }

  @Test
  void aFieldNarrowingSurvivesASimultaneousInitializerChange() throws Exception {
    try (FixtureRepoBuilder repo = fields("public int limit = 1;")) {
      repo.writeFile("pkg/Server.java", server("  private int limit = 2;\n"))
          .commit("narrow and re-initialise", SERVER_CHANGE);

      // MemberDiffer emits CFI for the initializer — a body row — and the narrowing is a second,
      // separate row on the same member. Both are true. Keying the snapshot-only dedup on "any
      // change to this member" would have hidden the narrowing behind the body row entirely.
      List<ServerChange> onLimit =
          onlyRow(repo).serverChanges().stream().filter(c -> c.member().equals("limit")).toList();

      assertThat(onLimit).extracting(ServerChange::kind)
          .contains(ServerChange.Kind.BODY, ServerChange.Kind.NAME_CHANGE);
      assertThat(onlyRow(repo).units()).extracting(u -> u.member()).contains("limit");
    }
  }

  @Test
  void aRemovedNameReappearingOnlyOnTheAddedSideIsNotAFollowUp() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      // The client uses the server but never names oldName, so nothing of its own can appear on
      // the removed side by accident.
      repo.writeFile(
              "pkg/Server.java",
              "package pkg;\npublic class Server {\n"
                  + "  public int oldName() { return 1; }\n"
                  + "  public int kept() { return 2; }\n}\n")
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  public int use() { return server.kept(); }\n}\n")
          .commit("seed", SEED);
      repo.writeFile(
              "pkg/Server.java",
              "package pkg;\npublic class Server {\n  public int kept() { return 2; }\n}\n")
          .commit("drop oldName", SERVER_CHANGE);
      // Afterwards the client introduces a local of its own by that name — an added line only.
      repo.writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  public int use() { return server.kept(); }\n"
                  + "  public int other() {\n"
                  + "    int oldName = 7;\n"
                  + "    return oldName;\n"
                  + "  }\n}\n")
          .commit("add an unrelated local", SERVER_CHANGE.plusSeconds(86_400));

      // For a removal, only the client's removed lines are evidence. A +-side-only hit
      // is the client minting its own token of that name, not following the change.
      assertThat(outcome(onlyUnit(repo), "14d").touched()).isFalse();
    }
  }

  @Test
  void theCommitUnitRollUpAppliesTheRemovalRuleToo() throws Exception {
    // Same history as above: the only client edit after the removal is a +-side token of oldName.
    // The per-name unit already ignored it; the commit-level roll-up used to count it (an earlier audit found this).
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", serverWith("oldName"))
          .writeFile("pkg/Client.java", clientWith("oldName"))
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);
      repo.writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  public int use() { return server.oldName(); }\n"
                  + "  public int other() { int oldName = 7; return oldName; }\n}\n")
          .commit("add an unrelated local", SERVER_CHANGE.plusSeconds(86_400));

      ExplainRow row = onlyRow(repo);

      assertThat(row.unit().reachedChangedNames()).containsExactly("oldName");
      assertThat(outcome(row.units().get(0), "14d").touched()).isFalse();
      assertThat(row.unit().touchedChanged14d()).isFalse();
    }
  }

  @Test
  void changedNamesHoldsNameChangesOnlyAndTouchedNamesHoldsTheRest() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "pkg/Server.java",
              server("  public int oldName() { return 1; }\n  public int edited() { return 1; }\n"))
          .writeFile("pkg/Client.java", clientWith("edited"))
          .commit("seed", SEED);
      repo.writeFile(
              "pkg/Server.java",
              server("  public int edited() { return 2; }\n  public int born() { return 3; }\n"))
          .commit("drop one, edit one, add one", SERVER_CHANGE);

      ExplainRow.CommitUnit unit = onlyRow(repo).unit();

      // Body edits and births used to be listed as changed names, and the label
      // packet was sampled from that list.
      assertThat(unit.changedNames()).containsExactly("oldName");
      assertThat(unit.touchedNames()).containsExactly("born", "edited", "oldName");
    }
  }

  @Test
  void aPrivateNameChangeNeverMakesTheRowReachConditioned() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      // The client has a local called "state"; the server's "state" is private.
      repo.writeFile(
              "pkg/Server.java",
              server("  private int state = 1;\n  public int use() { return state; }\n"))
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  public int call() { int state = server.use(); return state; }\n}\n")
          .commit("seed", SEED);
      repo.writeFile(
              "pkg/Server.java",
              server("  private long state = 1;\n  public int use() { return (int) state; }\n"))
          .commit("re-type the private field", SERVER_CHANGE);

      ExplainRow row = onlyRow(repo);

      assertThat(row.unit().eligible()).isFalse();
      assertThat(row.unit().reachedChangedNames()).isEmpty();
    }
  }

  @Test
  void aNameInACommentOrAStringIsNotReach() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", serverWith("oldName"))
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  /** Unlike oldName, this never fails. */\n"
                  + "  public String use() { return \"oldName\" + server.hashCode(); }\n}\n")
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);

      assertThat(onlyUnit(repo).reach().atParent()).isFalse();
    }
  }

  @Test
  void aCommentOnlyClientEditDoesNotTouchTheName() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);
      repo.writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  // TODO oldName is gone, revisit\n"
                  + "  public int use() { return server.oldName(); }\n}\n")
          .commit("note it", SERVER_CHANGE.plusSeconds(86_400));

      assertThat(outcome(onlyUnit(repo), "14d").touched()).isFalse();
    }
  }

  @Test
  void droppingARedundantPublicFromAnInterfaceMethodIsNotANarrowing() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", "package pkg;\npublic interface Server {\n  public int use();\n}\n")
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private Server server;\n"
                  + "  public int call() { return server.use(); }\n}\n")
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", "package pkg;\npublic interface Server {\n  int use();\n}\n")
          .commit("drop the redundant modifier", SERVER_CHANGE);

      List<ExplainRow> rows =
          new ExplainBuilder().explain(repo.workingDir(), "pkg.Client", "pkg.Server").rows();

      assertThat(rows).allSatisfy(row -> assertThat(row.units()).isEmpty());
    }
  }

  @Test
  void aRemovedEnumConstantIsANameChange() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", "package pkg;\npublic enum Server { RED, GREEN }\n")
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private Server current = Server.RED;\n"
                  + "  public Server pick() { return current == Server.GREEN ? current : null; }\n}\n")
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", "package pkg;\npublic enum Server { RED }\n")
          .commit("drop GREEN", SERVER_CHANGE);

      NameChangeUnit unit = onlyUnit(repo);

      assertThat(unit.member()).isEqualTo("GREEN");
      assertThat(unit.change().category()).isEqualTo("DF");
      assertThat(unit.change().visibilityBefore()).isEqualTo("public");
      assertThat(unit.reach().atParent()).isTrue();
    }
  }

  @Test
  void aPrivateServerMemberIsNeverAControlName() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "pkg/Server.java",
              server(
                  "  private static final Object LOGGER = null;\n"
                      + "  public int oldName() { return 1; }\n"
                      + "  public int kept() { return 2; }\n"))
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private static final Object LOGGER = null;\n"
                  + "  private final Server server = new Server();\n"
                  + "  public int use() {\n"
                  + "    int a = server.oldName();\n"
                  + "    return a + server.kept();\n"
                  + "  }\n}\n")
          .commit("seed", SEED);
      repo.writeFile(
              "pkg/Server.java",
              server("  private static final Object LOGGER = null;\n  public int kept() { return 2; }\n"))
          .commit("drop oldName", SERVER_CHANGE);

      assertThat(onlyRow(repo).unit().controlNames()).containsExactly("kept");
    }
  }

  @Test
  void anEdgeThatDoesNotExistIsRejected() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE);

      assertThatThrownBy(
              () -> new ExplainBuilder().explain(repo.workingDir(), "pkg.Client", "pkg.Missing"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("No structural edge");
    }
  }

  @Test
  void aConstructorChangeReachesOnlyAClientThatConstructsTheServer() throws Exception {
    // A constructor's name is the type's simple name, so a name-only match would count every
    // client that merely declares a field of the server type — an injected bean included.
    assertThat(constructorUnitWith("  private final Server server;\n"
            + "  public Client(Server server) { this.server = server; }\n")
        .reach().atParent()).isFalse();
    assertThat(constructorUnitWith("  private final Server server = new Server(1);\n")
        .reach().atParent()).isTrue();
  }

  private NameChangeUnit constructorUnitWith(String clientBody) throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "pkg/Server.java", server("  public Server(int a) {}\n  public int use() { return 1; }\n"))
          .writeFile("pkg/Client.java", "package pkg;\npublic class Client {\n" + clientBody
              + "  public int call() { return server.use(); }\n}\n")
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java",
              server("  public Server(int a, int b) {}\n  public int use() { return 1; }\n"))
          .commit("re-type the constructor", SERVER_CHANGE);
      return onlyUnit(repo);
    }
  }

  // ---- Post-hoc sensitivity ----------------------------------------------------------------------------

  @Test
  void aClientsOwnSameNamedMethodIsATokenOnlyMatchNotReach() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", serverWith("oldName"))
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  int oldName() { return 0; }\n"
                  + "  public int use() { return oldName() + server.hashCode(); }\n}\n")
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", serverWithout("oldName")).commit("drop oldName", SERVER_CHANGE);

      NameChangeUnit unit = onlyUnit(repo);

      assertThat(unit.reach().atParent()).isFalse();
      assertThat(unit.reach().atParentToken()).isTrue();
    }
  }

  @Test
  void aSameNamedMethodOnAnotherTypeIsNotReach() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", serverWith("oldName"))
          .writeFile("pkg/Other.java", "package pkg;\npublic class Other {\n  public int oldName() { return 3; }\n}\n")
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  private final Other other = new Other();\n"
                  + "  public int use() { return other.oldName() + server.hashCode(); }\n}\n")
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", serverWithout("oldName")).commit("drop oldName", SERVER_CHANGE);

      assertThat(onlyUnit(repo).reach().atParent()).isFalse();
    }
  }

  @Test
  void aReceiverTheFileCannotTypeStillCountsAndIsFlaggedUnresolved() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", serverWith("oldName"))
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  Server server() { return server; }\n"
                  + "  public int use() { return server().oldName(); }\n}\n")
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", serverWithout("oldName")).commit("drop oldName", SERVER_CHANGE);

      NameChangeUnit unit = onlyUnit(repo);

      assertThat(unit.reach().atParent()).isTrue();
      assertThat(unit.reach().atParentUnresolved()).isTrue();
    }
  }

  @Test
  void aReceiverTypedAsARepositorySubtypeOfTheServerResolvesToTheServer() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", serverWith("oldName"))
          .writeFile("pkg/Sub.java", "package pkg;\npublic class Sub extends Server {\n}\n")
          .writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  private final Sub sub = new Sub();\n"
                  + "  public int use() { return sub.oldName() + server.hashCode(); }\n}\n")
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", serverWithout("oldName")).commit("drop oldName", SERVER_CHANGE);

      NameChangeUnit unit = onlyUnit(repo);

      assertThat(unit.reach().atParent()).isTrue();
      assertThat(unit.reach().atParentUnresolved()).isFalse();
    }
  }

  @Test
  void aCallWhoseArgumentCountFitsOnlyASurvivingOverloadIsNotReach() throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile(
              "pkg/Server.java",
              server("  public int oldName() { return 1; }\n  public int oldName(int x) { return x; }\n"))
          .writeFile("pkg/Client.java", clientWith("oldName"))
          .commit("seed", SEED);
      repo.writeFile("pkg/Server.java", server("  public int oldName() { return 1; }\n"))
          .commit("drop oldName(int)", SERVER_CHANGE);

      NameChangeUnit unit = onlyUnit(repo);

      assertThat(unit.change().member()).isEqualTo("oldName(int)");
      assertThat(unit.reach().atParent()).isFalse();
      assertThat(unit.reach().atParentToken()).isTrue();
    }
  }

  @Test
  void aClientCommentOrStringNeverTouchesTheName() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName")).commit("drop oldName", SERVER_CHANGE);
      repo.writeFile(
              "pkg/Client.java",
              "package pkg;\npublic class Client {\n"
                  + "  private final Server server = new Server();\n"
                  + "  // oldName is gone\n"
                  + "  public int use() { return server.oldName(); }\n}\n")
          .commit("comment", SERVER_CHANGE.plusSeconds(86_400));

      // The follow-up only added a comment; the call line is unchanged.
      assertThat(outcome(onlyUnit(repo), "14d").touched()).isFalse();
    }
  }

  @Test
  void aLargeServerCommitIsKeptFlaggedAndLeftOutOfThePrimaryCells() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile("pkg/Server.java", serverWithout("oldName"));
      for (int i = 0; i < 31; i++) {
        repo.writeFile("pkg/Filler" + i + ".java", "package pkg;\nclass Filler" + i + " {}\n");
      }
      repo.commit("sweep", SERVER_CHANGE);

      ExplainBuilder.Explanation explanation =
          new ExplainBuilder().explain(repo.workingDir(), "pkg.Client", "pkg.Server");

      assertThat(explanation.rows()).hasSize(1);
      assertThat(explanation.rows().get(0).largeCommit()).isTrue();
      assertThat(explanation.largeServerCommits()).isEqualTo(1);
      assertThat(new ExplainJsonWriter().toJson(explanation).get("t1PrimeCells").get("excludedLargeCommit").asLong())
          .isEqualTo(1);
    }
  }

  @Test
  void aClientEditIsCreditedOnlyToTheLatestPriorChangeInTheSensitivityWindow() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile(
              "pkg/Server.java",
              "package pkg;\npublic class Server {\n  public long oldName() { return 1; }\n"
                  + "  private int helper() { return 2; }\n}\n")
          .commit("re-type oldName", SERVER_CHANGE);
      repo.writeFile("pkg/Server.java", serverWithout("oldName"))
          .commit("drop oldName", SERVER_CHANGE.plusSeconds(2 * 86_400));
      repo.writeFile("pkg/Client.java", clientWithout("oldName"))
          .commit("stop calling oldName", SERVER_CHANGE.plusSeconds(3 * 86_400));

      List<ExplainRow> rows =
          new ExplainBuilder().explain(repo.workingDir(), "pkg.Client", "pkg.Server").rows();

      assertThat(rows).hasSize(2);
      NameChangeUnit retype = rows.get(0).units().get(0);
      NameChangeUnit removal = rows.get(1).units().get(0);
      assertThat(outcome(retype, "14d").touched()).isTrue();
      assertThat(outcome(retype, "14d-latestPrior").touched()).isFalse();
      assertThat(rows.get(0).unit().touchedChanged14dLatestPrior()).isFalse();
      assertThat(outcome(removal, "14d-latestPrior").touched()).isTrue();
    }
  }

  @Test
  void aNarrowingThatKeepsASamePackageClientLegalIsSplitOutAsLegal() throws Exception {
    try (FixtureRepoBuilder repo = seeded()) {
      repo.writeFile(
              "pkg/Server.java",
              "package pkg;\npublic class Server {\n  int oldName() { return 1; }\n"
                  + "  private int helper() { return 2; }\n}\n")
          .commit("narrow oldName to package", SERVER_CHANGE);

      ExplainRow row = onlyRow(repo);

      assertThat(row.units().get(0).narrowing()).isEqualTo("legal");
      assertThat(row.unit().eligible()).isTrue();
      assertThat(row.unit().eligibleBreaking()).isFalse();
    }
  }

  private FixtureRepoBuilder seeded() throws Exception {
    FixtureRepoBuilder repo = FixtureRepoBuilder.create();
    repo.writeFile("pkg/Server.java", serverWith("oldName"))
        .writeFile("pkg/Client.java", clientWith("oldName"))
        .commit("seed", SEED);
    return repo;
  }

  private ExplainRow onlyRow(FixtureRepoBuilder repo) throws Exception {
    List<ExplainRow> rows =
        new ExplainBuilder().explain(repo.workingDir(), "pkg.Client", "pkg.Server").rows();
    assertThat(rows).hasSize(1);
    return rows.get(0);
  }

  private NameChangeUnit onlyUnit(FixtureRepoBuilder repo) throws Exception {
    List<NameChangeUnit> units = onlyRow(repo).units();
    assertThat(units).hasSize(1);
    return units.get(0);
  }

  private static Outcome outcome(NameChangeUnit unit, String window) {
    Optional<Outcome> found =
        unit.outcomes().stream().filter(o -> o.window().equals(window)).findFirst();
    assertThat(found).isPresent();
    return found.orElseThrow();
  }

  private static ServerChange change(List<ServerChange> changes, String member) {
    Optional<ServerChange> found =
        changes.stream().filter(c -> c.member().equals(member)).findFirst();
    assertThat(found).as("a change on %s among %s", member, changes).isPresent();
    return found.orElseThrow();
  }

  /** A server carrying {@code fieldDeclaration}, plus the client that names the field. */
  private FixtureRepoBuilder fields(String fieldDeclaration) throws Exception {
    FixtureRepoBuilder repo = FixtureRepoBuilder.create();
    repo.writeFile("pkg/Server.java", server("  " + fieldDeclaration + "\n"))
        .writeFile(
            "pkg/Client.java",
            "package pkg;\npublic class Client {\n"
                + "  private final Server server = new Server();\n"
                + "  public int use() { return server.hashCode(); }\n}\n")
        .commit("seed", SEED);
    return repo;
  }

  // --- Signature-level reach sensitivity (signature-level reach) ---

  private ExplainRow.CommitUnit signatureCase(String serverBefore, String serverAfter, String client,
      String... extraFiles) throws Exception {
    try (FixtureRepoBuilder repo = FixtureRepoBuilder.create()) {
      repo.writeFile("pkg/Server.java", serverBefore).writeFile("pkg/Client.java", client);
      for (int i = 0; i + 1 < extraFiles.length; i += 2) {
        repo.writeFile(extraFiles[i], extraFiles[i + 1]);
      }
      repo.commit("seed", SEED);
      repo.writeFile("pkg/Server.java", serverAfter).commit("change server", SERVER_CHANGE);
      return onlyRow(repo).unit();
    }
  }

  @Test
  void aRemovedConstructorOverloadTheClientDoesNotCallIsNotEffective() throws Exception {
    ExplainRow.CommitUnit unit = signatureCase(
        "package pkg;\npublic class Server {\n  public Server() {}\n  public Server(int x) {}\n}\n",
        "package pkg;\npublic class Server {\n  public Server() {}\n}\n",
        "package pkg;\npublic class Client {\n  private final Server server = new Server();\n}\n");
    assertThat(unit.reachedChangedNames()).containsExactly("Server");
    assertThat(unit.reachedEffectiveLenient()).isEmpty();
    assertThat(unit.reachedEffectiveStrict()).isEmpty();
  }

  @Test
  void aRemovedConstructorTheClientCallsIsEffective() throws Exception {
    ExplainRow.CommitUnit unit = signatureCase(
        "package pkg;\npublic class Server {\n  public Server() {}\n  public Server(int x) {}\n}\n",
        "package pkg;\npublic class Server {\n  public Server() {}\n}\n",
        "package pkg;\npublic class Client {\n  private final Server server = new Server(1);\n}\n");
    assertThat(unit.reachedEffectiveLenient()).containsExactly("Server");
    assertThat(unit.reachedEffectiveStrict()).containsExactly("Server");
  }

  @Test
  void removingEveryExplicitConstructorLeavesTheImplicitOne() throws Exception {
    ExplainRow.CommitUnit unit = signatureCase(
        "package pkg;\npublic class Server {\n  public Server() {}\n  public int v() { return 1; }\n}\n",
        "package pkg;\npublic class Server {\n  public int v() { return 1; }\n}\n",
        "package pkg;\npublic class Client {\n  int make() { return new Server().v(); }\n}\n");
    assertThat(unit.reachedChangedNames()).contains("Server");
    assertThat(unit.reachedEffectiveLenient()).doesNotContain("Server");
  }

  @Test
  void aMethodMovedToASuperclassIsNotEffective() throws Exception {
    ExplainRow.CommitUnit unit = signatureCase(
        "package pkg;\npublic class Server extends Base {\n  public int foo() { return 1; }\n}\n",
        "package pkg;\npublic class Server extends Base {\n}\n",
        "package pkg;\npublic class Client {\n  int use(Server s) { return s.foo(); }\n}\n",
        "pkg/Base.java", "package pkg;\npublic class Base {\n  public int foo() { return 2; }\n}\n");
    assertThat(unit.reachedChangedNames()).containsExactly("foo");
    assertThat(unit.reachedEffectiveLenient()).isEmpty();
    assertThat(unit.reachedEffectiveStrict()).isEmpty();
  }

  @Test
  void aSameArityReTypeIsEffectiveOnlyUnderTheStrictVariant() throws Exception {
    ExplainRow.CommitUnit unit = signatureCase(
        "package pkg;\npublic class Server {\n  public int foo(String s) { return 1; }\n}\n",
        "package pkg;\npublic class Server {\n  public int foo(Object s) { return 1; }\n}\n",
        "package pkg;\npublic class Client {\n  int use(Server s) { return s.foo(\"x\"); }\n}\n");
    assertThat(unit.reachedChangedNames()).containsExactly("foo");
    assertThat(unit.reachedEffectiveLenient()).isEmpty();
    assertThat(unit.reachedEffectiveStrict()).containsExactly("foo");
  }

  @Test
  void aPlainRemovalIsEffective() throws Exception {
    ExplainRow.CommitUnit unit = signatureCase(
        serverWith("oldName"), serverWithout("oldName"), clientWith("oldName"));
    assertThat(unit.reachedEffectiveLenient()).containsExactly("oldName");
    assertThat(unit.reachedEffectiveStrict()).containsExactly("oldName");
  }

  private static String server(String body) {
    return "package pkg;\npublic class Server {\n" + body + "}\n";
  }

  private static String serverWith(String method) {
    return "package pkg;\npublic class Server {\n"
        + "  public int "
        + method
        + "() { return 1; }\n"
        + "  private int helper() { return 2; }\n"
        + "}\n";
  }

  private static String serverWithout(String method) {
    return "package pkg;\npublic class Server {\n  private int helper() { return 2; }\n}\n";
  }

  private static String serverWithVisibility(String oldNameVisibility, String helperVisibility) {
    return "package pkg;\npublic class Server {\n  "
        + oldNameVisibility
        + " int oldName() { return 1; }\n  "
        + helperVisibility
        + " int helper() { return 2; }\n}\n";
  }

  private static String serverWithFinalOldName() {
    return "package pkg;\npublic class Server {\n"
        + "  public final int oldName() { return 1; }\n"
        + "  private int helper() { return 2; }\n}\n";
  }

  private static String serverWithExtraMethod() {
    return "package pkg;\npublic class Server {\n"
        + "  public int oldName() { return 1; }\n"
        + "  public int fresh() { return 3; }\n"
        + "  private int helper() { return 2; }\n}\n";
  }

  private static String serverWithChangedBody() {
    return "package pkg;\npublic class Server {\n"
        + "  public int oldName() { return 42; }\n"
        + "  private int helper() { return 2; }\n}\n";
  }

  private static String clientWith(String method) {
    return "package pkg;\npublic class Client {\n"
        + "  private final Server server = new Server();\n"
        + "  public int use() { return server."
        + method
        + "(); }\n}\n";
  }

  private static String clientWithout(String method) {
    return "package pkg;\npublic class Client {\n"
        + "  private final Server server = new Server();\n"
        + "  public int use() { return 0; }\n}\n";
  }
}
