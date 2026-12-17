package chc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import chc.Chc;
import chc.fixture.AdviceFixture;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class AdviseCommandTest {

  @TempDir Path tmp;

  @Test
  void adviceCoversDiagnosesExclusionsMatchingAndConfidence() throws Exception {
    Path audit = tmp.resolve("audit");
    AdviceFixture.writeAuditDir(audit);
    Path out = tmp.resolve("out");

    int exit = new CommandLine(new Chc()).execute("advise", audit.toString(), "-o", out.toString());

    assertThat(exit).isZero();
    assertThat(out.resolve("advice.json")).exists();
    assertThat(out.resolve("advice.md")).exists();
    JsonNode advice = new ObjectMapper().readTree(out.resolve("advice.json").toFile());
    assertThat(texts(advice.get("predictiveMetrics"))).containsExactly("lcom", "ca", "idc", "cocc");

    assertThat(advice.get("repo").asText()).isEqualTo("shop-service");

    // Test, IT, Test*, Stub*, nested test, mocks-package and gatling classes never get a card, even
    // with extreme values; digest-only entities (a deleted class) get none either.
    List<String> entities = new ArrayList<>();
    advice.get("cards").forEach(c -> entities.add(c.get("entity").asText()));
    assertThat(entities)
        .noneMatch(e -> e.endsWith("Test") || e.endsWith("IT") || e.startsWith("gatling."))
        .doesNotContain(
            "org.sohagroup.app.pkgA.TestElf",
            "org.sohagroup.app.pkgA.StubResultSet",
            "org.sohagroup.app.pkgA.FooTest$Inner",
            "org.sohagroup.app.pkgA.FooTest.Inner",
            "org.sohagroup.app.mocks.Recorder",
            "org.sohagroup.app.cycle.Deleted");
    advice.get("cards").forEach(c -> assertThat(c.get("evidence").get("lcom").asDouble()).isLessThan(900.0));

    // GOD_CLASS: lcom, wmc and cbo are at the top of the repo; two hotspot flags plus a
    // predictive cited metric gives high confidence. Distance: 2 of 3 dependents are cross-package
    // (the test-class dependent is not counted).
    JsonNode god = card(advice, "org.sohagroup.app.pkgA.OrderService");
    assertThat(codes(god)).contains("GOD_CLASS");
    assertThat(god.get("confidence").asText()).isEqualTo("high");
    assertThat(god.get("evidence").get("lcom").asDouble()).isEqualTo(30.0);
    assertThat(god.get("balance").get("distance").asDouble()).isCloseTo(2.0 / 3.0, within(1e-9));
    assertThat(god.get("diagnoses").get(0).get("move").asText())
        .isEqualTo("Extract Class: split into cohesive groups of methods/fields");

    // Renamed package: the volatility entry under the old fqn is matched by unique simple name.
    JsonNode utils = card(advice, "org.sohagroup.app.util.Utils");
    assertThat(codes(utils)).contains("UNSTABLE_HUB");
    assertThat(utils.get("evidence").get("vHat").asDouble()).isEqualTo(0.5);
    assertThat(utils.get("balance").get("volatility").asDouble()).isEqualTo(0.5);
    assertThat(utils.get("confidence").asText()).isEqualTo("medium");

    // Ambiguous simple name (two volatility entries called Helper): not matched, so no hub advice.
    JsonNode helper = card(advice, "org.sohagroup.app.cache.Helper");
    assertThat(codes(helper)).doesNotContain("UNSTABLE_HUB");
    assertThat(helper.get("evidence").get("vHat").isNull()).isTrue();
    assertThat(helper.get("balance").get("volatility").asDouble()).isZero();

    assertThat(entities).doesNotContain("org.sohagroup.app.dto.OrderDTO");

    // Unshielded client from the idc table, with a predictive metric (idc) but no flags.
    assertThat(codes(card(advice, "org.sohagroup.app.gateway.Client")))
        .contains("UNSHIELDED_CLIENT");
    assertThat(card(advice, "org.sohagroup.app.gateway.Client").get("confidence").asText())
        .isEqualTo("medium");

    // A known package flagged PACKAGE_CYCLE gets a package card: no strength, no metric evidence,
    // priority from the bonuses only. A package that holds no class of this audit gets none.
    JsonNode cycle = card(advice, "org.sohagroup.app.util");
    assertThat(cycle.get("kind").asText()).isEqualTo("package");
    assertThat(codes(cycle)).containsExactly("PACKAGE_CYCLE");
    assertThat(cycle.get("confidence").asText()).isEqualTo("low");
    assertThat(cycle.get("balance").get("strength").asDouble()).isZero();
    assertThat(cycle.get("priority").asDouble()).isCloseTo(0.15, within(1e-9));
    assertThat(cycle.get("evidence").get("lcom").isNull()).isTrue();
    assertThat(cycle.get("evidence").get("percentiles").size()).isZero();
    assertThat(entities).doesNotContain("org.sohagroup.app.cycle");
    assertThat(card(advice, "org.sohagroup.app.pkgA.OrderService").get("kind").asText()).isEqualTo("class");

    // Flag-derived diagnoses cite no predictive metric: cocc is predictive here, yet two flags and
    // HIDDEN_COUPLING alone give only medium.
    JsonNode coupled = card(advice, "org.sohagroup.app.pkgA.Coupled");
    assertThat(codes(coupled)).containsExactly("HIDDEN_COUPLING");
    assertThat(coupled.get("confidence").asText()).isEqualTo("medium");

    // Data-class guard covers concrete accessor-only classes only: real branching still gets
    // GOD_CLASS, and an interface keeps WIDE_API.
    assertThat(codes(card(advice, "org.sohagroup.app.pkgA.Branchy"))).contains("GOD_CLASS");
    assertThat(codes(card(advice, "org.sohagroup.app.api.Port"))).contains("WIDE_API");

    // vHat fallback ignores volatility entries that are classes of this audit (old.Gate), so Gate
    // matches the one remaining entry.
    JsonNode gate = card(advice, "org.sohagroup.app.net.Gate");
    assertThat(codes(gate)).contains("UNSTABLE_HUB");
    assertThat(gate.get("evidence").get("vHat").asDouble()).isEqualTo(0.8);

    // Cards are ranked by priority, and the balance score is strength * volatility * (0.5 + 0.5 * distance).
    double previous = Double.POSITIVE_INFINITY;
    for (JsonNode c : advice.get("cards")) {
      double priority = c.get("priority").asDouble();
      assertThat(priority).isLessThanOrEqualTo(previous);
      previous = priority;
      JsonNode b = c.get("balance");
      double expected =
          b.get("strength").asDouble()
              * b.get("volatility").asDouble()
              * (0.5 + 0.5 * b.get("distance").asDouble());
      assertThat(b.get("score").asDouble()).isCloseTo(expected, within(1e-9));
    }

    assertThat(Files.readString(out.resolve("advice.md")))
        .contains("## 1. ")
        .contains("org.sohagroup.app.pkgA.OrderService");
  }

  @Test
  void zeroThresholdsGiveNoCards() throws Exception {
    Path audit = tmp.resolve("zeros");
    Files.createDirectories(audit);
    String row =
        "{\"classFqn\":\"org.x.C%d\",\"abstractness\":\"CONCRETE\",\"lcom\":0,\"wmc\":0,\"rfc\":0,\"cbo\":0,\"ca\":0,\"ce\":0,\"publicApiSurface\":0}";
    Files.writeString(
        audit.resolve("audit.json"),
        "{\"classMetrics\":[" + String.format(row, 1) + "," + String.format(row, 2) + "]}");
    Files.writeString(audit.resolve("graph.jsonl"), "");

    int exit = new CommandLine(new Chc()).execute("advise", audit.toString());

    assertThat(exit).isZero();
    JsonNode advice = new ObjectMapper().readTree(audit.resolve("advice.json").toFile());
    assertThat(advice.get("cards")).isEmpty();
    assertThat(advice.get("repo").asText()).isEqualTo("zeros");
  }

  @Test
  void writesIntoTheAuditDirectoryByDefault() throws Exception {
    Path audit = tmp.resolve("audit");
    AdviceFixture.writeAuditDir(audit);

    int exit = new CommandLine(new Chc()).execute("advise", audit.toString());

    assertThat(exit).isZero();
    assertThat(audit.resolve("advice.json")).exists();
    assertThat(audit.resolve("advice.md")).exists();
  }

  @Test
  void failsWhenTheAuditDirectoryHasNoGraph() throws Exception {
    Path audit = tmp.resolve("audit");
    AdviceFixture.writeAuditDir(audit);
    Files.delete(audit.resolve("graph.jsonl"));

    int exit = new CommandLine(new Chc()).execute("advise", audit.toString());

    assertThat(exit).isEqualTo(1);
  }

  private static org.assertj.core.data.Offset<Double> within(double d) {
    return org.assertj.core.data.Offset.offset(d);
  }

  private static JsonNode card(JsonNode advice, String entity) {
    for (JsonNode c : advice.get("cards")) {
      if (c.get("entity").asText().equals(entity)) {
        return c;
      }
    }
    throw new AssertionError("no card for " + entity);
  }

  private static List<String> codes(JsonNode card) {
    List<String> out = new ArrayList<>();
    card.get("diagnoses").forEach(d -> out.add(d.get("code").asText()));
    return out;
  }

  private static List<String> texts(JsonNode array) {
    List<String> out = new ArrayList<>();
    array.forEach(t -> out.add(t.asText()));
    return out;
  }
}
