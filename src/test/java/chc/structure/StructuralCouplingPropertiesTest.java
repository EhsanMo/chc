package chc.structure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Encodes the five formal Coupling properties from Briand/Morasca/Basili
 * ({@code ref40_briand_morasca.pdf}, Definition 7) as hand-written example cases against
 * {@code uses()} and {@code |UAS(c,s)|} — the two structural metrics the classifier depends on
 * out as load-bearing. No property-based-testing library is
 * introduced; each test directly encodes one property, traceable to Coupling.I–V.
 */
class StructuralCouplingPropertiesTest {

  private final StructuralGraphBuilder builder = new StructuralGraphBuilder();

  private static Optional<PairMetrics> pair(List<PairMetrics> all, String client, String server) {
    return all.stream()
        .filter(p -> p.key().client().equals(client) && p.key().server().equals(server))
        .findFirst();
  }

  @Test
  void couplingOneAndTwo_emptyClientHasNoNegativeSizeAndNoPair(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Server.java", "package pkg; public class Server { public void ping() {} }")
        .write("pkg/Client.java", "package pkg; public class Client { }");

    List<PairMetrics> pairs = builder.build(tempDir);

    assertThat(pair(pairs, "pkg.Client", "pkg.Server")).isEmpty();
    assertThat(pairs).allSatisfy(p -> assertThat(p.usedApiSurface().size()).isGreaterThanOrEqualTo(0));
  }

  @Test
  void couplingThree_addingATouchedMemberNeverShrinksTheUsedApiSurface(@TempDir Path tempDir)
      throws IOException {
    Path before = tempDir.resolve("before");
    Path after = tempDir.resolve("after");
    StructuralFixture.create(before)
        .write(
            "pkg/Server.java",
            "package pkg; public class Server { public void ping() {} public void pong() {} }")
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { server.ping(); }
            }
            """);
    StructuralFixture.create(after)
        .write(
            "pkg/Server.java",
            "package pkg; public class Server { public void ping() {} public void pong() {} }")
        .write(
            "pkg/Client.java",
            """
            package pkg;
            public class Client {
              private Server server = new Server();
              public void go() { server.ping(); server.pong(); }
            }
            """);

    int uasBefore = pair(builder.build(before), "pkg.Client", "pkg.Server").orElseThrow()
        .usedApiSurface().size();
    int uasAfter = pair(builder.build(after), "pkg.Client", "pkg.Server").orElseThrow()
        .usedApiSurface().size();

    assertThat(uasAfter).isGreaterThanOrEqualTo(uasBefore);
  }

  @Test
  void couplingFive_disjointUsageMergesAdditively(@TempDir Path tempDir) throws IOException {
    // Uses a local Server variable per method (not a shared instance field) so the two
    // halves' used-API surfaces are genuinely disjoint after merging: each method's
    // local-variable-usage member is keyed by that method's own signature.
    StructuralFixture.create(tempDir)
        .write(
            "pkg/Server.java",
            "package pkg; public class Server { public void ping() {} public void pong() {} }")
        .write(
            "pkg/ClientA.java",
            """
            package pkg;
            public class ClientA {
              public void goA() { Server server = new Server(); server.ping(); }
            }
            """)
        .write(
            "pkg/ClientB.java",
            """
            package pkg;
            public class ClientB {
              public void goB() { Server server = new Server(); server.pong(); }
            }
            """)
        .write(
            "pkg/MergedClient.java",
            """
            package pkg;
            public class MergedClient {
              public void goA() { Server server = new Server(); server.ping(); }
              public void goB() { Server server = new Server(); server.pong(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);
    int uasA = pair(pairs, "pkg.ClientA", "pkg.Server").orElseThrow().usedApiSurface().size();
    int uasB = pair(pairs, "pkg.ClientB", "pkg.Server").orElseThrow().usedApiSurface().size();
    int uasMerged =
        pair(pairs, "pkg.MergedClient", "pkg.Server").orElseThrow().usedApiSurface().size();

    assertThat(uasMerged).isEqualTo(uasA + uasB);
  }

  @Test
  void couplingFour_overlappingUsageMergesToStrictlyLessThanTheSum(@TempDir Path tempDir)
      throws IOException {
    StructuralFixture.create(tempDir)
        .write("pkg/Server.java", "package pkg; public class Server { public void ping() {} }")
        .write(
            "pkg/ClientA.java",
            """
            package pkg;
            public class ClientA {
              public void goA() { Server server = new Server(); server.ping(); }
            }
            """)
        .write(
            "pkg/ClientB.java",
            """
            package pkg;
            public class ClientB {
              public void goB() { Server server = new Server(); server.ping(); }
            }
            """)
        .write(
            "pkg/MergedClient.java",
            """
            package pkg;
            public class MergedClient {
              public void goA() { Server server = new Server(); server.ping(); }
              public void goB() { Server server = new Server(); server.ping(); }
            }
            """);

    List<PairMetrics> pairs = builder.build(tempDir);
    int uasA = pair(pairs, "pkg.ClientA", "pkg.Server").orElseThrow().usedApiSurface().size();
    int uasB = pair(pairs, "pkg.ClientB", "pkg.Server").orElseThrow().usedApiSurface().size();
    int uasMerged =
        pair(pairs, "pkg.MergedClient", "pkg.Server").orElseThrow().usedApiSurface().size();

    assertThat(uasMerged).isLessThan(uasA + uasB);
  }
}
