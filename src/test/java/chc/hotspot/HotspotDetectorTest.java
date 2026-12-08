package chc.hotspot;

import static org.assertj.core.api.Assertions.assertThat;

import chc.history.Transaction;
import chc.structure.PairMetrics;
import chc.structure.StructuralFixture;
import chc.structure.StructuralGraphBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HotspotDetectorTest {

  private final HotspotDetector detector = new HotspotDetector();
  private final StructuralGraphBuilder structuralBuilder = new StructuralGraphBuilder();

  private static Transaction coChangeTx(String... entities) {
    return new Transaction("sha", "msg", Instant.EPOCH, 0, List.of(), Set.of(entities), 0);
  }

  private static List<Transaction> repeated(int times, String... entities) {
    List<Transaction> txs = new ArrayList<>();
    for (int i = 0; i < times; i++) {
      txs.add(coChangeTx(entities));
    }
    return txs;
  }

  @Test
  void flagsUnstableInterfaceWhenTwoDependentsBothCoChangeWithTheServer(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server { public void m() {} }
            """)
        .write(
            "pkg/ClientA.java",
            """
            package pkg;
            public class ClientA { private Server s = new Server(); void go() { s.m(); } }
            """)
        .write(
            "pkg/ClientB.java",
            """
            package pkg;
            public class ClientB { private Server s = new Server(); void go() { s.m(); } }
            """);
    List<PairMetrics> structural = structuralBuilder.build(tempDir);

    List<Transaction> survivors = new ArrayList<>();
    survivors.addAll(repeated(4, "pkg.ClientA", "pkg.Server"));
    survivors.addAll(repeated(4, "pkg.ClientB", "pkg.Server"));

    List<HotspotFinding> findings = detector.detect(structural, survivors, 4);

    assertThat(findings)
        .anyMatch(
            f ->
                f.type() == HotspotType.UNSTABLE_INTERFACE
                    && f.members().equals(Set.of("pkg.ClientA", "pkg.ClientB", "pkg.Server")));
  }

  @Test
  void flagsModularityViolationForSamePackageUndeclaredCoChange() {
    List<Transaction> survivors = repeated(4, "pkg.A", "pkg.B");

    List<HotspotFinding> findings = detector.detect(List.of(), survivors, 4);

    assertThat(findings)
        .containsExactly(
            new HotspotFinding(HotspotType.MODULARITY_VIOLATION, Set.of("pkg.A", "pkg.B")));
  }

  @Test
  void flagsCrossingForDifferentPackageUndeclaredCoChange() {
    List<Transaction> survivors = repeated(4, "pkg1.A", "pkg2.B");

    List<HotspotFinding> findings = detector.detect(List.of(), survivors, 4);

    assertThat(findings)
        .containsExactly(new HotspotFinding(HotspotType.CROSSING, Set.of("pkg1.A", "pkg2.B")));
  }

  @Test
  void doesNotFlagUndeclaredCoChangeBelowThreshold() {
    List<Transaction> survivors = repeated(3, "pkg.A", "pkg.B");

    List<HotspotFinding> findings = detector.detect(List.of(), survivors, 4);

    assertThat(findings).isEmpty();
  }

  @Test
  void flagsCliqueForThreeMutuallyCoChangingClasses() {
    List<Transaction> survivors = new ArrayList<>();
    survivors.addAll(repeated(4, "pkg.X", "pkg.Y"));
    survivors.addAll(repeated(4, "pkg.Y", "pkg.Z"));
    survivors.addAll(repeated(4, "pkg.X", "pkg.Z"));

    List<HotspotFinding> findings = detector.detect(List.of(), survivors, 4);

    assertThat(findings)
        .anyMatch(
            f ->
                f.type() == HotspotType.CLIQUE
                    && f.members().equals(Set.of("pkg.X", "pkg.Y", "pkg.Z")));
  }

  @Test
  void flagsPackageCycleWhenStructuralEdgesCycleAcrossPackagesWithCoChangeSupport(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkga/A.java",
            """
            package pkga;
            import pkgb.B;
            public class A { private B b = new B(); void go() { b.m(); } }
            """)
        .write(
            "pkgb/B.java",
            """
            package pkgb;
            public class B { public void m() {} }
            """)
        .write(
            "pkgb/C.java",
            """
            package pkgb;
            import pkga.D;
            public class C { private D d = new D(); void go() { d.n(); } }
            """)
        .write(
            "pkga/D.java",
            """
            package pkga;
            public class D { public void n() {} }
            """);
    List<PairMetrics> structural = structuralBuilder.build(tempDir);

    List<Transaction> survivors = new ArrayList<>();
    survivors.addAll(repeated(4, "pkga.A", "pkgb.B"));
    survivors.addAll(repeated(4, "pkgb.C", "pkga.D"));

    List<HotspotFinding> findings = detector.detect(structural, survivors, 4);

    assertThat(findings)
        .anyMatch(
            f ->
                f.type() == HotspotType.PACKAGE_CYCLE
                    && f.members().equals(Set.of("pkga", "pkgb")));
  }
}
