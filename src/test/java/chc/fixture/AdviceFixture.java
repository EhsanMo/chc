package chc.fixture;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** An audit output directory (audit.json, graph.jsonl) with classes that get advice cards. */
public final class AdviceFixture {

  private AdviceFixture() {}

  private static String cls(String fqn, int lcom, int wmc, int rfc, int cbo, int ca, int ce, int pas) {
    return cls(fqn, "CONCRETE", -1, lcom, wmc, rfc, cbo, ca, ce, pas);
  }

  /** abstractness as written by the audit (CONCRETE, ABSTRACT, INTERFACE); wmcCc below 0 leaves wmc_cc out. */
  private static String cls(
      String fqn, String abstractness, int wmcCc, int lcom, int wmc, int rfc, int cbo, int ca, int ce, int pas) {
    return String.format(
        "{\"classFqn\":\"%s\",\"abstractness\":\"%s\",%s\"lcom\":%d,\"wmc\":%d,\"rfc\":%d,\"cbo\":%d,\"ca\":%d,\"ce\":%d,\"publicApiSurface\":%d}",
        fqn, abstractness, wmcCc < 0 ? "" : "\"wmc_cc\":" + wmcCc + ",", lcom, wmc, rfc, cbo, ca, ce, pas);
  }

  private static String idc(String fqn, int outDegree, double idcNet, int shield) {
    return String.format(
        "{\"clientFqn\":\"%s\",\"outDegree\":%d,\"idcNet\":%s,\"idcShield\":%d,\"idcAbsorbed\":0}",
        fqn, outDegree, idcNet, shield);
  }

  public static void writeAuditDir(Path dir) throws Exception {
    Files.createDirectories(dir);
    List<String> classes = new ArrayList<>();
    List<String> idcRows = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      String fqn = "org.sohagroup.app.pkgA.C" + i;
      classes.add(cls(fqn, i, i, i, i, 0, 1, 1));
      idcRows.add(idc(fqn, 1, 0.01, 1));
    }
    classes.add(cls("org.sohagroup.app.pkgA.OrderService", 30, 60, 120, 25, 0, 2, 10));
    // Accessor-only bean: top lcom/wmc/api but rfc ~ wmc, so no GOD_CLASS / WIDE_API.
    classes.add(cls("org.sohagroup.app.dto.OrderDTO", 40, 50, 52, 24, 30, 0, 50));
    classes.add(cls("org.sohagroup.app.gateway.Client", 0, 0, 0, 1, 0, 1, 1));
    classes.add(cls("org.sohagroup.app.util.Utils", 0, 0, 0, 0, 40, 3, 1));
    classes.add(cls("org.sohagroup.app.cache.Helper", 0, 0, 0, 0, 50, 3, 60));
    // A concrete class with rfc ~ wmc but real branching (wmc_cc/wmc = 3) is not a data class.
    classes.add(cls("org.sohagroup.app.pkgA.Branchy", "CONCRETE", 165, 30, 55, 57, 25, 0, 0, 5));
    // An interface with a wide API and rfc == wmc: the data-class guard only covers concrete classes.
    classes.add(cls("org.sohagroup.app.api.Port", "INTERFACE", 20, 0, 20, 20, 1, 35, 0, 80));
    // Volatility: a volatility entry that is itself a class (old.Gate) must not make Gate ambiguous.
    classes.add(cls("org.sohagroup.app.net.Gate", 0, 0, 0, 0, 60, 0, 1));
    classes.add(cls("org.sohagroup.app.old.Gate", 0, 0, 0, 0, 0, 0, 0));
    // HIDDEN_COUPLING only, with two flags: the flag-derived diagnosis cites no predictive metric.
    classes.add(cls("org.sohagroup.app.pkgA.Coupled", 0, 0, 0, 0, 0, 0, 0));
    // Excluded: must never produce a card or shape the percentiles.
    classes.add(cls("org.sohagroup.app.pkgA.TestElf", 900, 900, 900, 900, 900, 900, 900));
    classes.add(cls("org.sohagroup.app.pkgA.StubResultSet", 900, 900, 900, 900, 900, 900, 900));
    classes.add(cls("org.sohagroup.app.pkgA.FooTest$Inner", 900, 900, 900, 900, 900, 900, 900));
    classes.add(cls("org.sohagroup.app.pkgA.FooTest.Inner", 900, 900, 900, 900, 900, 900, 900));
    classes.add(cls("org.sohagroup.app.mocks.Recorder", 900, 900, 900, 900, 900, 900, 900));
    classes.add(cls("org.sohagroup.app.pkgA.OrderServiceTest", 900, 900, 900, 900, 900, 900, 900));
    classes.add(cls("org.sohagroup.app.pkgA.OrderServiceIT", 900, 900, 900, 900, 900, 900, 900));
    classes.add(cls("gatling.simulations.LoadSim", 900, 900, 900, 900, 900, 900, 900));
    idcRows.add(idc("org.sohagroup.app.gateway.Client", 30, 0.9, 0));
    idcRows.add(idc("org.sohagroup.app.pkgA.OrderServiceIT", 99, 1.0, 0));

    String digest =
        """
        {"entity":"org.sohagroup.app.pkgA.OrderService","flags":["CLIQUE","MODULARITY_VIOLATION"],"findingCount":3,"coChangeSupport":5,"structuralDependents":3},
        {"entity":"org.sohagroup.app.util.Utils","flags":["UNSTABLE_INTERFACE"],"findingCount":1,"coChangeSupport":1,"structuralDependents":2},
        {"entity":"org.sohagroup.app.pkgA.Coupled","flags":["MODULARITY_VIOLATION","CLIQUE"],"findingCount":2,"coChangeSupport":4,"structuralDependents":0},
        {"entity":"org.sohagroup.app.util","flags":["PACKAGE_CYCLE"],"findingCount":1,"coChangeSupport":0,"structuralDependents":0},
        {"entity":"org.sohagroup.app.cycle.Deleted","flags":["PACKAGE_CYCLE","MODULARITY_VIOLATION"],"findingCount":2,"coChangeSupport":0,"structuralDependents":0},
        {"entity":"org.sohagroup.app.cycle","flags":["PACKAGE_CYCLE"],"findingCount":1,"coChangeSupport":0,"structuralDependents":0},
        {"entity":"org.sohagroup.app.pkgA.OrderServiceTest","flags":["PACKAGE_CYCLE"],"findingCount":1,"coChangeSupport":0,"structuralDependents":0}
        """
            .strip();
    String volatility =
        """
        {"fqn":"org.sohagroup.app.pkgA.OrderService","interfaceChanging":0,"touching":2,"vHat":0.2},
        {"fqn":"org.sohagroup.mobin.esb.app.util.Utils","interfaceChanging":1,"touching":2,"vHat":0.5},
        {"fqn":"org.sohagroup.old.net.Gate","interfaceChanging":1,"touching":2,"vHat":0.8},
        {"fqn":"org.sohagroup.app.old.Gate","interfaceChanging":0,"touching":2,"vHat":0.1},
        {"fqn":"org.old.a.Helper","interfaceChanging":1,"touching":2,"vHat":0.9},
        {"fqn":"org.old.b.Helper","interfaceChanging":1,"touching":2,"vHat":0.9}
        """
            .strip();
    String scorecard =
        """
        {"name":"lcom","verdict":"PREDICTIVE"},
        {"name":"ca","verdict":"PREDICTIVE"},
        {"name":"idc","verdict":"PREDICTIVE"},
        {"name":"cbo","verdict":"NO_SIGNAL"},
        {"name":"wmc","verdict":"NO_SIGNAL"},
        {"name":"rfc","verdict":"NO_SIGNAL"},
        {"name":"usedApiSurfaceSize","verdict":"NO_SIGNAL"},
        {"name":"cocc","verdict":"PREDICTIVE"}
        """
            .strip();

    Files.writeString(
        dir.resolve("audit.json"),
        "{\"classMetrics\":[" + String.join(",", classes) + "],"
            + "\"idc\":[" + String.join(",", idcRows) + "],"
            + "\"hotspotDigest\":[" + digest + "],"
            + "\"volatility\":[" + volatility + "],"
            + "\"scorecardHoldout\":[" + scorecard + "]}");
    Files.writeString(dir.resolve("report.json"), "{\"repoPath\":\"/home/dev/shop-service/\"}");
    Files.writeString(
        dir.resolve("graph.jsonl"),
        """
        {"client":"org.sohagroup.app.web.Ctrl1","server":"org.sohagroup.app.pkgA.OrderService","uses":true}
        {"client":"org.sohagroup.app.web.Ctrl2","server":"org.sohagroup.app.pkgA.OrderService","uses":true}
        {"client":"org.sohagroup.app.pkgA.C0","server":"org.sohagroup.app.pkgA.OrderService","uses":true}
        {"client":"org.sohagroup.app.pkgA.OrderServiceTest","server":"org.sohagroup.app.pkgA.OrderService","uses":true}
        """);
  }
}
