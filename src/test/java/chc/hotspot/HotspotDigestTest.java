package chc.hotspot;

import static org.assertj.core.api.Assertions.assertThat;

import chc.classmetrics.Abstractness;
import chc.classmetrics.ClassMetrics;
import chc.history.Transaction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HotspotDigestTest {

  private static ClassMetrics metrics(String fqn, int ca) {
    return new ClassMetrics(
        fqn, 0, 0, 0, 0, 0, 0, 0, 0, 0, ca, 0.0, 0.0, 0.0, Abstractness.CONCRETE, 0, 0.0);
  }

  private static Transaction commit(String sha, Set<String> entities) {
    return new Transaction(sha, "msg", Instant.EPOCH, 1, List.of(), entities, 0);
  }

  /** A-B co-change 5, B-C 4, A-D 6; A-C never co-changes. */
  private static List<Transaction> survivors() {
    List<Transaction> out = new ArrayList<>();
    for (int i = 0; i < 5; i++) {
      out.add(commit("ab" + i, Set.of("pkg.A", "pkg.B")));
    }
    for (int i = 0; i < 4; i++) {
      out.add(commit("bc" + i, Set.of("pkg.B", "pkg.C")));
    }
    for (int i = 0; i < 6; i++) {
      out.add(commit("ad" + i, Set.of("pkg.A", "pkg.D")));
    }
    return out;
  }

  private static List<HotspotFinding> findings() {
    return List.of(
        new HotspotFinding(HotspotType.MODULARITY_VIOLATION, Set.of("pkg.A", "pkg.D")),
        new HotspotFinding(HotspotType.CLIQUE, Set.of("pkg.A", "pkg.B", "pkg.C")),
        new HotspotFinding(HotspotType.PACKAGE_CYCLE, Set.of("pkg", "other")));
  }

  private static List<ClassMetrics> classes() {
    return List.of(
        metrics("pkg.A", 3), metrics("pkg.B", 0), metrics("pkg.C", 0), metrics("pkg.D", 0));
  }

  private static HotspotDigestEntry entry(List<HotspotDigestEntry> digest, String entity) {
    return digest.stream().filter(e -> e.entity().equals(entity)).findFirst().orElseThrow();
  }

  @Test
  void rankingOrdersByFlagCountThenSupportThenEntity() {
    List<HotspotDigestEntry> digest =
        HotspotDigest.build(findings(), classes(), survivors());

    assertThat(digest.stream().map(HotspotDigestEntry::entity).toList())
        .containsExactly("pkg.A", "pkg.D", "pkg.B", "pkg.C", "other", "pkg");

    HotspotDigestEntry a = entry(digest, "pkg.A");
    assertThat(a.flags()).containsExactly(HotspotType.MODULARITY_VIOLATION, HotspotType.CLIQUE);
    assertThat(a.findingCount()).isEqualTo(2);
    assertThat(a.coChangeSupport()).as("max over its finding members (A-D=6)").isEqualTo(6);
    assertThat(a.structuralDependents()).isEqualTo(3);
  }

  @Test
  void packageEntityHasNullSupportAndDependents() {
    List<HotspotDigestEntry> digest =
        HotspotDigest.build(findings(), classes(), survivors());

    HotspotDigestEntry pkg = entry(digest, "pkg");
    assertThat(pkg.flags()).containsExactly(HotspotType.PACKAGE_CYCLE);
    assertThat(pkg.findingCount()).isEqualTo(1);
    assertThat(pkg.coChangeSupport()).isNull();
    assertThat(pkg.structuralDependents()).isNull();
  }

  @Test
  void classAbsentFromClassMetricsStillGetsSupportButNoDependents() {
    List<Transaction> survivors = new ArrayList<>(survivors());
    for (int i = 0; i < 2; i++) {
      survivors.add(commit("ae" + i, Set.of("pkg.A", "pkg.E")));
    }
    List<HotspotFinding> findings =
        List.of(
            new HotspotFinding(HotspotType.MODULARITY_VIOLATION, Set.of("pkg.A", "pkg.E")),
            new HotspotFinding(HotspotType.PACKAGE_CYCLE, Set.of("pkg", "other")));

    List<HotspotDigestEntry> digest = HotspotDigest.build(findings, classes(), survivors);

    HotspotDigestEntry e = entry(digest, "pkg.E");
    assertThat(e.flags()).containsExactly(HotspotType.MODULARITY_VIOLATION);
    assertThat(e.coChangeSupport()).as("class is not a package, so support is computed").isEqualTo(2);
    assertThat(e.structuralDependents()).as("no ClassMetrics row, so unknown").isNull();
    HotspotDigestEntry pkg = entry(digest, "pkg");
    assertThat(pkg.coChangeSupport()).isNull();
    assertThat(pkg.structuralDependents()).isNull();
  }

  @Test
  void buildIsDeterministicRegardlessOfInputOrder() {
    List<HotspotDigestEntry> first = HotspotDigest.build(findings(), classes(), survivors());

    List<HotspotFinding> reversedFindings = new ArrayList<>(findings());
    Collections.reverse(reversedFindings);
    List<ClassMetrics> reversedClasses = new ArrayList<>(classes());
    Collections.reverse(reversedClasses);
    List<Transaction> reversedSurvivors = new ArrayList<>(survivors());
    Collections.reverse(reversedSurvivors);

    assertThat(HotspotDigest.build(reversedFindings, reversedClasses, reversedSurvivors))
        .isEqualTo(first);
    assertThat(HotspotDigest.build(findings(), classes(), survivors())).isEqualTo(first);
  }
}
