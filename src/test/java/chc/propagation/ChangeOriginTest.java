package chc.propagation;

import static org.assertj.core.api.Assertions.assertThat;

import chc.changes.AtomicChange;
import chc.changes.MethodSignature;
import chc.history.Transaction;
import chc.structure.PairKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link ChangeOrigin} and {@link RippleChainBuilder}.
 *
 * <p>Fixture: u → s → c chain. When u has an EXPOSING commit within [t − Δ, t], s's commit is
 * SECONDARY. When s has no upstream EXPOSING, s's commit is PRIMARY.
 */
class ChangeOriginTest {

  private static final Duration DELTA = Duration.ofDays(14);
  private static final Instant T1 = Instant.parse("2024-01-01T00:00:00Z");
  private static final Instant T2 = Instant.parse("2024-01-05T00:00:00Z");
  private static final Instant T3 = Instant.parse("2024-01-10T00:00:00Z");

  @Test
  void selfOriginatedCommitIsPrimary() {
    // s has no upstream EXPOSING → PRIMARY
    PairKey sAsClient = new PairKey("s.S", "u.U");
    PairKey sAsServer = new PairKey("c.C", "s.S");
    Set<PairKey> allPairs = Set.of(sAsClient, sAsServer);

    // u has no EXPOSING commits
    Map<PairKey, List<CommitClassification>> classificationsByPair = new LinkedHashMap<>();
    classificationsByPair.put(sAsClient, List.of());

    ChangeOrigin origin = new ChangeOrigin(classificationsByPair, allPairs);
    Origin result = origin.classify("s.S", T2, DELTA);

    assertThat(result).isEqualTo(Origin.PRIMARY);
  }

  @Test
  void upstreamExposingWithinWindowMakesSecondary() {
    // u had an EXPOSING commit at T1, s commits at T2 (within [T2−Δ, T2] = [Dec 18, T2])
    PairKey sAsClient = new PairKey("s.S", "u.U");
    PairKey sAsServer = new PairKey("c.C", "s.S");
    Set<PairKey> allPairs = Set.of(sAsClient, sAsServer);

    CommitClassification uExposing =
        new CommitClassification(
            "u-sha",
            T1,
            Visibility.EXPOSING,
            List.of(new AtomicChange.ChangeMethod("u.U", new MethodSignature("foo", List.of()), true)));
    Map<PairKey, List<CommitClassification>> classificationsByPair = new LinkedHashMap<>();
    classificationsByPair.put(sAsClient, List.of(uExposing));

    ChangeOrigin origin = new ChangeOrigin(classificationsByPair, allPairs);
    Origin result = origin.classify("s.S", T2, DELTA);

    assertThat(result).isEqualTo(Origin.SECONDARY);
  }

  @Test
  void upstreamExposingOutsideWindowStaysPrimary() {
    // u had an EXPOSING commit at T1 (Jan 1), s commits at T3 (Jan 10).
    // [T3−Δ, T3] = [Dec 27, Jan 10]. T1 is within this window, so it IS secondary.
    // Let's use a commit far outside: T1 is within 14 days of T2, but let's test with a
    // commit that's definitely outside.
    Instant farPast = Instant.parse("2023-12-01T00:00:00Z");
    Instant commitTime = Instant.parse("2024-06-01T00:00:00Z");

    PairKey sAsClient = new PairKey("s.S", "u.U");
    PairKey sAsServer = new PairKey("c.C", "s.S");
    Set<PairKey> allPairs = Set.of(sAsClient, sAsServer);

    CommitClassification uExposing =
        new CommitClassification(
            "u-sha",
            farPast,
            Visibility.EXPOSING,
            List.of(new AtomicChange.ChangeMethod("u.U", new MethodSignature("foo", List.of()), true)));
    Map<PairKey, List<CommitClassification>> classificationsByPair = new LinkedHashMap<>();
    classificationsByPair.put(sAsClient, List.of(uExposing));

    ChangeOrigin origin = new ChangeOrigin(classificationsByPair, allPairs);
    Origin result = origin.classify("s.S", commitTime, DELTA);

    assertThat(result).isEqualTo(Origin.PRIMARY);
  }

  @Test
  void upstreamHiddenDoesNotMakeSecondary() {
    // u had a HIDDEN commit — only EXPOSING counts for SECONDARY classification
    PairKey sAsClient = new PairKey("s.S", "u.U");
    PairKey sAsServer = new PairKey("c.C", "s.S");
    Set<PairKey> allPairs = Set.of(sAsClient, sAsServer);

    CommitClassification uHidden =
        new CommitClassification(
            "u-sha",
            T1,
            Visibility.HIDDEN,
            List.of(new AtomicChange.ChangeMethod("u.U", new MethodSignature("foo", List.of()), false)));
    Map<PairKey, List<CommitClassification>> classificationsByPair = new LinkedHashMap<>();
    classificationsByPair.put(sAsClient, List.of(uHidden));

    ChangeOrigin origin = new ChangeOrigin(classificationsByPair, allPairs);
    Origin result = origin.classify("s.S", T2, DELTA);

    assertThat(result).isEqualTo(Origin.PRIMARY);
  }

  @Test
  void depth2Chain_SECONDARY_TAGGING() {
    // u → s → c chain: u EXPOSING at T1, s SECONDARY at T2, c co-changes at T2.
    PairKey sAsClient = new PairKey("s.S", "u.U");
    PairKey cAsClient = new PairKey("c.C", "s.S");
    Set<PairKey> allPairs = Set.of(sAsClient, cAsClient);

    CommitClassification uExposing =
        new CommitClassification(
            "u-sha",
            T1,
            Visibility.EXPOSING,
            List.of(new AtomicChange.ChangeMethod("u.U", new MethodSignature("foo", List.of()), true)));
    Map<PairKey, List<CommitClassification>> classificationsByPair = new LinkedHashMap<>();
    classificationsByPair.put(sAsClient, List.of(uExposing));

    ChangeOrigin changeOrigin = new ChangeOrigin(classificationsByPair, allPairs);
    RippleChainBuilder chainBuilder = new RippleChainBuilder(changeOrigin, allPairs);

    // s's commit at T2 is SECONDARY (u EXPOSING in window)
    CommitClassification sCommit =
        new CommitClassification(
            "s-sha",
            T2,
            Visibility.EXPOSING,
            List.of(new AtomicChange.ChangeMethod("s.S", new MethodSignature("bar", List.of()), true)));
    List<CommitClassification> serverCommits = List.of(sCommit);
    List<Boolean> clientCoChanged = List.of(true);

    RippleChainBuilder.PropagationMatrices matrices =
        chainBuilder.buildMatrices("s.S", serverCommits, clientCoChanged, DELTA);

    // s's commit should be SECONDARY → goes into secondaryMatrix
    assertThat(matrices.secondaryMatrix().tp()).isEqualTo(1);
    assertThat(matrices.primaryMatrix().tp()).isEqualTo(0);
  }

  @Test
  void selfOriginated_PRIMARY_TAGGING() {
    // s → c with no upstream u → PRIMARY
    PairKey sAsClient = new PairKey("s.S", "u.U");
    PairKey cAsClient = new PairKey("c.C", "s.S");
    Set<PairKey> allPairs = Set.of(sAsClient, cAsClient);

    // u has no EXPOSING commits
    Map<PairKey, List<CommitClassification>> classificationsByPair = new LinkedHashMap<>();
    classificationsByPair.put(sAsClient, List.of());

    ChangeOrigin changeOrigin = new ChangeOrigin(classificationsByPair, allPairs);
    RippleChainBuilder chainBuilder = new RippleChainBuilder(changeOrigin, allPairs);

    CommitClassification sCommit =
        new CommitClassification(
            "s-sha",
            T2,
            Visibility.EXPOSING,
            List.of(new AtomicChange.ChangeMethod("s.S", new MethodSignature("bar", List.of()), true)));
    List<CommitClassification> serverCommits = List.of(sCommit);
    List<Boolean> clientCoChanged = List.of(true);

    RippleChainBuilder.PropagationMatrices matrices =
        chainBuilder.buildMatrices("s.S", serverCommits, clientCoChanged, DELTA);

    // s's commit is PRIMARY → goes into primaryMatrix
    assertThat(matrices.primaryMatrix().tp()).isEqualTo(1);
    assertThat(matrices.secondaryMatrix().tp()).isEqualTo(0);
  }
}
