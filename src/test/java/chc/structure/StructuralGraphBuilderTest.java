package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StructuralGraphBuilderTest {

  private final StructuralGraphBuilder builder = new StructuralGraphBuilder();

  private static Optional<PairMetrics> pair(List<PairMetrics> all, String client, String server) {
    return all.stream()
        .filter(p -> p.key().client().equals(client) && p.key().server().equals(server))
        .findFirst();
  }

  @Test
  void methodCallOnAFieldIsUsesWithTheCalledMethodInTheUsedApiSurface(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { server.ping(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    Optional<PairMetrics> clientToServer = pair(pairs, "pkg.Client", "pkg.Server");
    assertThat(clientToServer).isPresent();
    assertThat(clientToServer.get().uses()).isTrue();
    assertThat(clientToServer.get().usedApiSurface())
        .anyMatch(
            member ->
                member instanceof UsedApiMember.MethodLevel m && m.methodName().equals("ping"));
    assertThat(pair(pairs, "pkg.Server", "pkg.Client")).isEmpty();
  }

  @Test
  void aSymlinkedJavaFileIsNeverReadAsProjectSource(@TempDir Path tempDir) throws IOException {
    String server = """
        package pkg;
        public class Server {
          public void ping() {}
        }
        """;
    String client = """
        package pkg;
        public class Client {
          private Server server = new Server();
          public void go() { server.ping(); }
        }
        """;
    // Control: with a regular Server.java the pair exists.
    StructuralFixture.create(Files.createDirectories(tempDir.resolve("regular")))
        .write("pkg/Server.java", server)
        .write("pkg/Client.java", client);
    assertThat(pair(builder.build(tempDir.resolve("regular")), "pkg.Client", "pkg.Server"))
        .isPresent();

    // Server.java is a link to a file outside the project: it must not be read.
    Path outside = Files.createDirectories(tempDir.resolve("outside"));
    Path target = Files.writeString(outside.resolve("Server.java"), server);
    StructuralFixture linked = StructuralFixture.create(Files.createDirectories(tempDir.resolve("linked")));
    Files.createDirectories(tempDir.resolve("linked/pkg"));
    Files.createSymbolicLink(tempDir.resolve("linked/pkg/Server.java"), target);
    linked.write("pkg/Client.java", client);
    assertThat(pair(builder.build(tempDir.resolve("linked")), "pkg.Client", "pkg.Server")).isEmpty();
  }

  @Test
  void pairsWithANestedEndpointAreDroppedAndTheOuterClassKeepsTheNestedUsage(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
              public static class Part { public void poke() {} }
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server.Part part = new Server.Part();
              public void go() { part.poke(); }
              static class Worker {
                private Server server = new Server();
                void run() { server.ping(); }
              }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    // History only sees top-level types, so these pairs could never co-change.
    assertThat(pairs)
        .noneMatch(p -> p.key().client().contains("$") || p.key().client().endsWith(".Worker"))
        .noneMatch(p -> p.key().server().endsWith(".Part"));
    // Worker's call is still counted, on the top-level client.
    assertThat(pair(pairs, "pkg.Client", "pkg.Server")).isPresent();
    assertThat(pair(pairs, "pkg.Client", "pkg.Server").get().usedApiSurface())
        .anyMatch(
            member ->
                member instanceof UsedApiMember.MethodLevel m && m.methodName().equals("ping"));
  }

  @Test
  void directFieldAccessCountsTowardImplAccessRatio(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public int value;
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() {
                server.ping();
                int v = server.value;
              }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.implAccessRatio()).isGreaterThan(0.0);
    assertThat(clientToServer.implAccessRatio()).isLessThan(1.0);
  }

  @Test
  void superclassRelationshipIsUsesAndContributesClientMethodCountWeight(@TempDir Path tempDir)
      throws IOException {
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
            "pkg/Sub.java",
            """
            package pkg;
            public class Sub extends Base {
              public void a() {}
              public void b() {}
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics subToBase = pair(pairs, "pkg.Sub", "pkg.Base").orElseThrow();
    assertThat(subToBase.uses()).isTrue();
    assertThat(subToBase.clientMethodCount()).isEqualTo(2);
    assertThat(subToBase.sumImplAlpha()).isGreaterThanOrEqualTo(2.0);
  }

  @Test
  void localVariableAndParameterUsageContributeToInterfaceWeight(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              public void withParam(Server s) { s.ping(); }
              public void withLocal() { Server s = new Server(); s.ping(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.sumIfaceAlpha()).isGreaterThanOrEqualTo(2.0);
  }

  @Test
  void attributeReferenceCountIsVolumeNotDistinctCount(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public int value;
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() {
                int a = server.value;
                int b = server.value;
              }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.attributeReferenceCount()).isEqualTo(2);
    assertThat(clientToServer.usedApiSurface())
        .filteredOn(member -> member instanceof UsedApiMember.FieldLevel)
        .hasSize(1);
  }

  @Test
  void methodInvocationCountIsVolumeAndMethodSitePairsIsBreadth(
      @TempDir Path repeatedCallerDir, @TempDir Path distinctCallersDir) throws IOException {
    StructuralFixture.create(repeatedCallerDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() {
                server.ping();
                server.ping();
              }
            }
            """);

    PairMetrics repeatedCaller =
        pair(builder.build(repeatedCallerDir), "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(repeatedCaller.methodInvocationCount()).isEqualTo(2);
    assertThat(repeatedCaller.methodSitePairs()).hasSize(1);

    StructuralFixture.create(distinctCallersDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void a() { server.ping(); }
              public void b() { server.ping(); }
            }
            """);

    PairMetrics distinctCallers =
        pair(builder.build(distinctCallersDir), "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(distinctCallers.methodInvocationCount()).isEqualTo(2);
    assertThat(distinctCallers.methodSitePairs()).hasSize(2);
  }

  @Test
  void directSuperclassPairIsClassifiedAncestor(@TempDir Path tempDir) throws IOException {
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
            "pkg/Sub.java",
            """
            package pkg;
            public class Sub extends Base {
              public void a() {}
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics subToBase = pair(pairs, "pkg.Sub", "pkg.Base").orElseThrow();
    assertThat(subToBase.relationshipKind()).isEqualTo(RelationshipKind.ANCESTOR);
  }

  @Test
  void directInterfaceImplementationIsClassifiedAncestorToo(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Iface.java",
            """
            package pkg;
            public interface Iface {
              void doIt();
            }
            """)
        .write(
            "pkg/Impl.java",
            """
            package pkg;
            public class Impl implements Iface {
              public void doIt() {}
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics implToIface = pair(pairs, "pkg.Impl", "pkg.Iface").orElseThrow();
    assertThat(implToIface.relationshipKind()).isEqualTo(RelationshipKind.ANCESTOR);
  }

  @Test
  void transitiveAncestorTwoHopsAwayIsClassifiedAncestor(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/C.java",
            """
            package pkg;
            public class C {
              public void cMethod() {}
            }
            """)
        .write(
            "pkg/B.java",
            """
            package pkg;
            public class B extends C {
              public void bMethod() {}
            }
            """)
        .write(
            "pkg/A.java",
            """
            package pkg;
            public class A extends B {
              private C directRefToC = new C();
              public void aMethod() { directRefToC.cMethod(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics aToC = pair(pairs, "pkg.A", "pkg.C").orElseThrow();
    assertThat(aToC.relationshipKind()).isEqualTo(RelationshipKind.ANCESTOR);
  }

  @Test
  void unrelatedFieldUsagePairIsClassifiedOther(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { server.ping(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.relationshipKind()).isEqualTo(RelationshipKind.OTHER);
  }

  @Test
  void icpWeightSumsCalleeParameterCounts(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void one(int a) {}
              public void two(int a, int b) {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() {
                server.one(1);
                server.two(1, 2);
              }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.icpWeight()).isEqualTo(3);
  }

  @Test
  void callSiteWithNoEnclosingCallableStillCountsTowardCmAndIcp(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Helper.java",
            """
            package pkg;
            public class Helper {
              public static int compute() { return 1; }
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private int x = Helper.compute();
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToHelper = pair(pairs, "pkg.Client", "pkg.Helper").orElseThrow();
    assertThat(clientToHelper.methodInvocationCount()).isGreaterThanOrEqualTo(1);
    assertThat(clientToHelper.icpWeight()).isGreaterThanOrEqualTo(0);
    assertThat(clientToHelper.methodSitePairs())
        .anyMatch(site -> site.callerSignature().equals("<no-enclosing-callable>"));
  }

  @Test
  void skipsUnresolvableFilesWithoutFailingTheWholeBuild(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { server.ping(); }
            }
            """)
        .write("pkg/Broken.java", "package pkg; this is not valid java {{{");

    List<PairMetrics> pairs = builder.build(tempDir);

    assertThat(pair(pairs, "pkg.Client", "pkg.Server")).isPresent();
  }

  @Test
  void mpcCountsDistinctSendStatementsNotCallExpressions(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public int ping() { return 1; }
              public int pong() { return 2; }
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { int total = server.ping() + server.pong(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.mpc()).isEqualTo(1);
    assertThat(clientToServer.methodInvocationCount()).isEqualTo(2);
  }

  @Test
  void dacCountsAttributesDeclaredWithServerType(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server primary = new Server();
              private Server backup = new Server();
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.dac()).isEqualTo(2);
    assertThat(clientToServer.dacPrime()).isTrue();
  }

  @Test
  void dacPrimeIsFalseWhenServerNeverUsedAsAttributeType(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public static void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              public void go() { Server.ping(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.dac()).isEqualTo(0);
    assertThat(clientToServer.dacPrime()).isFalse();
  }

  @Test
  void dependencyKindsCapturesInheritanceFieldParamLocalReturnAndThrows(
      @TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public void ping() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client extends Server {
              private Server field = new Server();
              public void withParam(Server s) {}
              public Server withReturn() { return new Server(); }
              public void withLocal() { Server s = new Server(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.dependencyKinds())
        .contains(
            DependencyKind.INHERITANCE,
            DependencyKind.FIELD_TYPE,
            DependencyKind.PARAM_TYPE,
            DependencyKind.LOCAL_VAR,
            DependencyKind.RETURN_TYPE);
  }

  @Test
  void dependencyKindsNeverContainsStaticImportGap(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public static int CONST = 1;
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            import static pkg.Server.CONST;
            public class Client {
              public void go() { int x = CONST; }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    Optional<PairMetrics> clientToServer = pair(pairs, "pkg.Client", "pkg.Server");
    if (clientToServer.isPresent()) {
      assertThat(clientToServer.get().dependencyKinds())
          .doesNotContain(DependencyKind.STATIC_IMPORT);
    }
  }

  @Test
  void instabilityFactorIsUsedApiSurfaceSizeOverServerInterfaceSize(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            public class Server {
              public static void a() {}
              public static void b() {}
              public static void c() {}
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              public void go() {
                Server.a();
                Server.b();
              }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.instabilityFactor())
        .isCloseTo(2.0 / 3.0, org.assertj.core.data.Offset.offset(0.0001));
  }

  @Test
  void instabilityFactorIsZeroWhenServerIsOutsideAnalyzedSourceSet(@TempDir Path tempDir)
      throws IOException {
    // Status is an enum: resolvable (it's in-source, has an AST) so a pair is created, but
    // StructuralGraphBuilder.visit() only walks ClassOrInterfaceDeclaration nodes, so its
    // interfaceSizeByFqn never gets an entry for it — the real case the null-check guards.
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Status.java",
            """
            package pkg;
            public enum Status {
              ACTIVE, INACTIVE
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              public void go(Status status) {}
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToStatus = pair(pairs, "pkg.Client", "pkg.Status").orElseThrow();
    assertThat(clientToStatus.uses()).isTrue();
    assertThat(clientToStatus.instabilityFactor()).isEqualTo(0.0);
  }

  @Test
  void coccIsComputedForPairsWithSharedVocabulary(@TempDir Path tempDir) throws IOException {
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            """
            package pkg;
            /** Server for processing user requests. */
            public class Server {
              public void processUser(User u) {}
            }
            """)
        .write(
            "pkg/User.java",
            """
            package pkg;
            /** User domain object. */
            public class User {
              public String name;
            }
            """)
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go(User u) { server.processUser(u); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);

    PairMetrics clientToServer = pair(pairs, "pkg.Client", "pkg.Server").orElseThrow();
    assertThat(clientToServer.cocc()).isGreaterThanOrEqualTo(0.0);
    assertThat(clientToServer.cocc()).isLessThanOrEqualTo(1.0);
  }
}
