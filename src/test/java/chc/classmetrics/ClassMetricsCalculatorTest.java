package chc.classmetrics;

import static org.assertj.core.api.Assertions.assertThat;

import chc.structure.PairMetrics;
import chc.structure.StructuralFixture;
import chc.structure.StructuralGraphBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

class ClassMetricsCalculatorTest {

  private final ClassMetricsCalculator calculator = new ClassMetricsCalculator();
  private final StructuralGraphBuilder structuralGraphBuilder = new StructuralGraphBuilder();

  private Optional<ClassMetrics> metricsFor(List<ClassMetrics> all, String fqn) {
    return all.stream().filter(m -> m.classFqn().equals(fqn)).findFirst();
  }

  @Test
  void cboCountsAllCouplingWhileCboPrimeExcludesInheritancePairs(@TempDir Path tempDir)
      throws IOException {
    // Child->Base is an ANCESTOR pair (excluded from CBO'); Client<->Helper is OTHER
    // (a plain field-type + method-call coupling, included in both CBO and CBO').
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Base.java",
            """
            package pkg;
            public class Base {
              public void baseMethod() {}
            }
            """)
        .write(
            "pkg/Child.java",
            """
            package pkg;
            public class Child extends Base {
            }
            """)
        .write(
            "pkg/Helper.java",
            """
            package pkg;
            public class Helper {
              public void doWork() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Helper h;
              public void go() { h.doWork(); }
            }
            """);

    List<PairMetrics> pairs = structuralGraphBuilder.build(tempDir);
    List<ClassMetrics> classes = calculator.build(tempDir, pairs);

    assertThat(metricsFor(classes, "pkg.Base").orElseThrow().cbo()).isEqualTo(1);
    assertThat(metricsFor(classes, "pkg.Base").orElseThrow().cboPrime()).isEqualTo(0);
    assertThat(metricsFor(classes, "pkg.Child").orElseThrow().cbo()).isEqualTo(1);
    assertThat(metricsFor(classes, "pkg.Child").orElseThrow().cboPrime()).isEqualTo(0);
    assertThat(metricsFor(classes, "pkg.Client").orElseThrow().cbo()).isEqualTo(1);
    assertThat(metricsFor(classes, "pkg.Client").orElseThrow().cboPrime()).isEqualTo(1);
    assertThat(metricsFor(classes, "pkg.Helper").orElseThrow().cbo()).isEqualTo(1);
    assertThat(metricsFor(classes, "pkg.Helper").orElseThrow().cboPrime()).isEqualTo(1);
  }

  @Test
  void wmcDitNocAndRfcOnAKnownInheritanceAndCallFixture(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Base.java",
            """
            package pkg;
            public class Base {
              public void baseMethod() {}
            }
            """)
        .write(
            "pkg/Child.java",
            """
            package pkg;
            public class Child extends Base {
            }
            """)
        .write(
            "pkg/Helper.java",
            """
            package pkg;
            public class Helper {
              public void doWork() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Helper h;
              public void go() { h.doWork(); }
            }
            """);

    List<PairMetrics> pairs = structuralGraphBuilder.build(tempDir);
    List<ClassMetrics> classes = calculator.build(tempDir, pairs);

    ClassMetrics base = metricsFor(classes, "pkg.Base").orElseThrow();
    assertThat(base.wmc()).isEqualTo(1);
    assertThat(base.dit()).isEqualTo(1);
    assertThat(base.noc()).isEqualTo(1);
    assertThat(base.rfc()).isEqualTo(1);

    ClassMetrics child = metricsFor(classes, "pkg.Child").orElseThrow();
    assertThat(child.wmc()).isEqualTo(0);
    assertThat(child.dit()).isEqualTo(2);
    assertThat(child.noc()).isEqualTo(0);
    assertThat(child.rfc()).isEqualTo(0);

    ClassMetrics client = metricsFor(classes, "pkg.Client").orElseThrow();
    assertThat(client.wmc()).isEqualTo(1);
    assertThat(client.dit()).isEqualTo(1);
    assertThat(client.noc()).isEqualTo(0);
    assertThat(client.rfc()).isEqualTo(2);

    ClassMetrics helper = metricsFor(classes, "pkg.Helper").orElseThrow();
    assertThat(helper.wmc()).isEqualTo(1);
    assertThat(helper.dit()).isEqualTo(1);
    assertThat(helper.noc()).isEqualTo(0);
    assertThat(helper.rfc()).isEqualTo(1);
  }

  @Test
  void ditIsOneWhenSuperclassIsOutsideAnalyzedSourceSet(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/ExternalChild.java",
            """
            package pkg;
            public class ExternalChild extends java.lang.RuntimeException {
            }
            """);

    List<PairMetrics> pairs = structuralGraphBuilder.build(tempDir);
    List<ClassMetrics> classes = calculator.build(tempDir, pairs);

    assertThat(metricsFor(classes, "pkg.ExternalChild").orElseThrow().dit()).isEqualTo(1);
  }

  @Test
  void lcomSeparatesTwoDisjointFieldUsageClustersFromSharedOnes(@TempDir Path tempDir)
      throws IOException {
    // useA1/useA2 touch only `a`, useB1/useB2 touch only `b`: 4 cross-cluster pairs are
    // disjoint (P=4), the 2 same-cluster pairs share a field (Q=2) -> LCOM = 4-2 = 2.
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Cohesion.java",
            """
            package pkg;
            public class Cohesion {
              private int a;
              private int b;

              public void useA1() { a = 1; }
              public void useA2() { a = 2; }
              public void useB1() { b = 1; }
              public void useB2() { b = 2; }
            }
            """);

    List<PairMetrics> pairs = structuralGraphBuilder.build(tempDir);
    List<ClassMetrics> classes = calculator.build(tempDir, pairs);

    ClassMetrics cohesion = metricsFor(classes, "pkg.Cohesion").orElseThrow();
    assertThat(cohesion.wmc()).isEqualTo(4);
    assertThat(cohesion.lcom()).isEqualTo(2);
  }

  @Test
  void ceCaAndInstabilityMirrorTheDirectedPairGraph(@TempDir Path tempDir) throws IOException {
    // Child->Base (efferent for Child, afferent for Base) and Client->Helper (efferent for
    // Client, afferent for Helper) are the only uses()==true pairs in this fixture.
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Base.java",
            """
            package pkg;
            public class Base {
              public void baseMethod() {}
            }
            """)
        .write(
            "pkg/Child.java",
            """
            package pkg;
            public class Child extends Base {
            }
            """)
        .write(
            "pkg/Helper.java",
            """
            package pkg;
            public class Helper {
              public void doWork() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Helper h;
              public void go() { h.doWork(); }
            }
            """);

    List<PairMetrics> pairs = structuralGraphBuilder.build(tempDir);
    List<ClassMetrics> classes = calculator.build(tempDir, pairs);

    ClassMetrics base = metricsFor(classes, "pkg.Base").orElseThrow();
    assertThat(base.ce()).isEqualTo(0);
    assertThat(base.ca()).isEqualTo(1);
    assertThat(base.instability()).isEqualTo(0.0);

    ClassMetrics child = metricsFor(classes, "pkg.Child").orElseThrow();
    assertThat(child.ce()).isEqualTo(1);
    assertThat(child.ca()).isEqualTo(0);
    assertThat(child.instability()).isEqualTo(1.0);

    ClassMetrics helper = metricsFor(classes, "pkg.Helper").orElseThrow();
    assertThat(helper.ce()).isEqualTo(0);
    assertThat(helper.ca()).isEqualTo(1);
    assertThat(helper.instability()).isEqualTo(0.0);

    ClassMetrics client = metricsFor(classes, "pkg.Client").orElseThrow();
    assertThat(client.ce()).isEqualTo(1);
    assertThat(client.ca()).isEqualTo(0);
    assertThat(client.instability()).isEqualTo(1.0);
  }

  @Test
  void abstractnessClassifiesInterfaceAbstractClassAndConcreteClass(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Marker.java",
            """
            package pkg;
            public interface Marker {
            }
            """)
        .write(
            "pkg/AbstractBase.java",
            """
            package pkg;
            public abstract class AbstractBase {
              public abstract void doIt();
            }
            """)
        .write(
            "pkg/ConcreteThing.java",
            """
            package pkg;
            public class ConcreteThing {
            }
            """);

    List<PairMetrics> pairs = structuralGraphBuilder.build(tempDir);
    List<ClassMetrics> classes = calculator.build(tempDir, pairs);

    assertThat(metricsFor(classes, "pkg.Marker").orElseThrow().abstractness())
        .isEqualTo(Abstractness.INTERFACE);
    assertThat(metricsFor(classes, "pkg.AbstractBase").orElseThrow().abstractness())
        .isEqualTo(Abstractness.ABSTRACT);
    assertThat(metricsFor(classes, "pkg.ConcreteThing").orElseThrow().abstractness())
        .isEqualTo(Abstractness.CONCRETE);
  }

  @Test
  void publicApiSurfaceCountsOnlyPublicMembersDistinctFromWmc(@TempDir Path tempDir)
      throws IOException {
    // wmc counts both methods (2); publicApiSurface counts the public ctor + public field +
    // public method only (3) -- the two metrics diverge, which is the point of the comparison.
    StructuralFixture.create(tempDir)
        .write(
            "pkg/WithPublicField.java",
            """
            package pkg;
            public class WithPublicField {
              public int x;
              private int y;

              public WithPublicField() {}

              public void method() {}
              private void helper() {}
            }
            """);

    List<PairMetrics> pairs = structuralGraphBuilder.build(tempDir);
    List<ClassMetrics> classes = calculator.build(tempDir, pairs);

    ClassMetrics withPublicField = metricsFor(classes, "pkg.WithPublicField").orElseThrow();
    assertThat(withPublicField.wmc()).isEqualTo(2);
    assertThat(withPublicField.publicApiSurface()).isEqualTo(3);
  }

  @Test
  void dlreDsAndPdsAggregateAndReflectEachServersDirectClientInstabilityFactors(
      @TempDir Path tempDir) throws IOException {
    // IF(Child,Base) = |usedApiSurface|/interfaceSizeOf(Base) = 1/1 = 1.0 (the `extends`
    // edge is the only recorded member). IF(Client,Helper) = 2/1 = 2.0 (field decl `h` +
    // call `h.doWork()`, interfaceSizeOf(Helper) = 1 for its one public method).
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Base.java",
            """
            package pkg;
            public class Base {
              public void baseMethod() {}
            }
            """)
        .write(
            "pkg/Child.java",
            """
            package pkg;
            public class Child extends Base {
            }
            """)
        .write(
            "pkg/Helper.java",
            """
            package pkg;
            public class Helper {
              public void doWork() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Helper h;
              public void go() { h.doWork(); }
            }
            """);

    List<PairMetrics> pairs = structuralGraphBuilder.build(tempDir);
    List<ClassMetrics> classes = calculator.build(tempDir, pairs);

    ClassMetrics base = metricsFor(classes, "pkg.Base").orElseThrow();
    assertThat(base.dlre()).isEqualTo(1.0);
    assertThat(base.ds()).isEqualTo(0.5);

    ClassMetrics helper = metricsFor(classes, "pkg.Helper").orElseThrow();
    assertThat(helper.dlre()).isEqualTo(2.0);
    assertThat(helper.ds()).isEqualTo(1.0 / 3.0);

    ClassMetrics child = metricsFor(classes, "pkg.Child").orElseThrow();
    assertThat(child.dlre()).isEqualTo(0.0);
    assertThat(child.ds()).isEqualTo(1.0);

    ClassMetrics client = metricsFor(classes, "pkg.Client").orElseThrow();
    assertThat(client.dlre()).isEqualTo(0.0);
    assertThat(client.ds()).isEqualTo(1.0);

    List<PairwiseDesignStability> pds = calculator.pairwiseDesignStability(pairs);
    assertThat(pds)
        .filteredOn(p -> p.client().equals("pkg.Child") && p.server().equals("pkg.Base"))
        .extracting(PairwiseDesignStability::pds)
        .containsExactly(0.5);
    assertThat(pds)
        .filteredOn(p -> p.client().equals("pkg.Client") && p.server().equals("pkg.Helper"))
        .extracting(PairwiseDesignStability::pds)
        .containsExactly(1.0 / 3.0);
  }
}
