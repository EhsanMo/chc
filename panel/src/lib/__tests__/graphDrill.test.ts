import type { Bundle } from "../../types/bundle.js";
import type { GraphEdge, MethodEdge } from "../../types/contract.gen.js";
import {
  EGO_CAP,
  MAX_LINKS,
  buildScope,
  containerView,
  crumbsOf,
  depthOf,
  egoView,
  findClasses,
  formatAt,
  fqnOf,
  pairDetail,
  parseAt,
  ROOT_LEVEL,
  upOf,
} from "../graphDrill.js";
import { parseAuditJson, parseJsonl, parseReportJson } from "../parseReport.js";
import { makeAudit, makeBundle, makeEdge, readFixture } from "./fixtures.js";

const P = "com.example.app";
const cls = (rel: string): string => `${P}.${rel}`;

const OC = cls("owner.OwnerController");
const OR = cls("owner.OwnerRepository");
const O = cls("owner.Owner");
const OF = cls("owner.web.OwnerForm");
const LONELY = cls("owner.Lonely");
const PET = cls("pet.Pet");
const PC = cls("pet.PetController");
const PR = cls("pet.PetRepository");
const O2 = cls("owner2.Other");
const MAIN = cls("Main");

function edge(client: string, server: string, icp: number, extra: Partial<GraphEdge> = {}): GraphEdge {
  return makeEdge({ client, server, uses: true, icp, ca: 1, cm: 1, dependencyKinds: [], ...extra });
}

const GRAPH: GraphEdge[] = [
  edge(OC, PR, 0.9, { dependencyKinds: ["FIELD_TYPE"], ca: 3, cm: 2 }),
  edge(OC, OR, 0.8),
  edge(OC, O, 0.7),
  edge(OF, O, 0.6),
  edge(OR, O, 0.5),
  edge(O, PET, 0.4),
  edge(PC, OR, 0.3),
  edge(PC, PET, 0.2),
  edge(O2, O, 0.95),
  edge(PR, O, 0.99, { uses: false }),
  edge(MAIN, OC, 0.1),
  edge(LONELY, O, 0.9, { uses: false }),
];

const DIGEST = [
  { entity: OC, flags: ["CROSSING" as const], findingCount: 2, coChangeSupport: 1, structuralDependents: 1 },
  { entity: PC, flags: ["MODULARITY_VIOLATION" as const], findingCount: 1, coChangeSupport: 1, structuralDependents: 1 },
];

function bundleOf(graph: GraphEdge[] = GRAPH, extra: Partial<Bundle> = {}): Bundle {
  return makeBundle({ graph, audit: makeAudit({ hotspotDigest: DIGEST }), methods: [], ...extra });
}

const scope = buildScope(bundleOf());

describe("buildScope", () => {
  test("common root is the longest package prefix shared by all classes; ids are relative to it", () => {
    expect(scope.root).toBe(P);
    expect(scope.classes).toContain("owner.OwnerController");
    expect(scope.classes).toContain("Main");
    expect(Array.from(scope.packages).sort()).toEqual(["owner", "owner.web", "owner2", "pet"]);
    expect(fqnOf(scope, "owner.Owner")).toBe(O);
    expect(fqnOf(scope, "")).toBe(P);
  });

  test("a nested class belongs to the package of its outermost class", () => {
    const nested = buildScope(bundleOf([...GRAPH, edge(`${P}.owner.Owner.Inner`, PET, 0.1)]));
    expect(nested.packages.has("owner.Owner")).toBe(false);
    expect(nested.packages.has("owner")).toBe(true);
  });
});

describe("containerView (root and package)", () => {
  test("root view aggregates class pairs per package pair, intra-package pairs count as inside", () => {
    const v = containerView(scope, "");
    expect(v.nodes.map((n) => n.id)).toEqual(["owner", "owner2", "pet", "Main"]);
    expect(v.links.map((l) => [l.id, l.weight, l.weightKind])).toEqual([
      ["owner -> pet", 2, "pairs"],
      ["Main -> owner", 1, "pairs"],
      ["owner2 -> owner", 1, "pairs"],
      ["pet -> owner", 1, "pairs"],
    ]);
    const owner = v.nodes.find((n) => n.id === "owner")!;
    expect(owner).toMatchObject({ kind: "package", at: "p:owner", classCount: 5, insidePairs: 4, hotspotClasses: 1 });
    expect(owner.insideShare).toBeCloseTo(4 / 9);
    expect(v.nodes.find((n) => n.id === "pet")).toMatchObject({ insidePairs: 1, hotspotClasses: 1 });
    expect(v.links[0]!.pairs.map((e) => e.icp)).toEqual([0.9, 0.4]);
    expect(v.stats).toEqual({ classes: 10, inside: 10, out: 0, inn: 0, kept: 1 });
    expect(v.totalLinks).toBe(4);
    expect(v.hiddenLinks).toBe(0);
  });

  test("a class directly in the root package is a class node; class-to-class links carry ICP and a pair level", () => {
    const v = containerView(scope, "");
    const main = v.nodes.find((n) => n.id === "Main")!;
    expect(main).toMatchObject({ kind: "class", at: "c:Main", classCount: 1, insideShare: null });
    const classLink = containerView(scope, "owner").links.find((l) => l.id === "owner.OwnerController -> owner.Owner")!;
    expect(classLink).toMatchObject({ weightKind: "icp", weight: 0.7, at: `e:owner.OwnerController>owner.Owner` });
  });

  test("a satellite is the sibling or ancestor-level node that holds an outside end; owner2 is not owner", () => {
    const v = containerView(scope, "owner");
    expect(v.nodes.map((n) => [n.id, n.kind])).toEqual([
      ["owner.web", "package"],
      ["owner.Lonely", "class"],
      ["owner.Owner", "class"],
      ["owner.OwnerController", "class"],
      ["owner.OwnerRepository", "class"],
      ["Main", "satellite"],
      ["owner2", "satellite"],
      ["pet", "satellite"],
    ]);
    expect(v.nodes.some((n) => n.id.startsWith("owner2."))).toBe(false);
    expect(v.nodes.find((n) => n.id === "owner2")).toMatchObject({ at: "p:owner2", classCount: 1 });
    expect(v.nodes.find((n) => n.id === "Main")).toMatchObject({ at: "c:Main" });
    const toPet = v.links.find((l) => l.id === "owner.OwnerController -> pet")!;
    expect(toPet).toMatchObject({ satelliteEnd: "b", weightKind: "pairs", weight: 1 });
    expect(v.links.find((l) => l.id === "owner2 -> owner.Owner")).toMatchObject({ satelliteEnd: "a" });
    expect(v.stats).toEqual({ classes: 5, inside: 4, out: 2, inn: 3, kept: 4 / 9 });
  });

  test("the owner view does not see owner2 as a member (segment boundary)", () => {
    const v = containerView(scope, "owner");
    expect(v.stats.classes).toBe(5);
    expect(v.nodes.filter((n) => n.kind !== "satellite").every((n) => n.id === "owner.web" || n.id.startsWith("owner."))).toBe(true);
  });

  test("the cap keeps the top 40 links and reports the rest as hidden", () => {
    const pkgs = Array.from({ length: 45 }, (_, i) => cls(`p${i}.C${i}`));
    const fan = pkgs.slice(1).map((s) => edge(pkgs[0]!, s, 0.5));
    const big = buildScope(bundleOf(fan));
    const v = containerView(big, "");
    expect(MAX_LINKS).toBe(40);
    expect(v.totalLinks).toBe(44);
    expect(v.links).toHaveLength(40);
    expect(v.hiddenLinks).toBe(4);
  });

  test("minIcp hides links below the threshold; includeIsolated controls classes with no displayed links", () => {
    const shown = containerView(scope, "owner", { minIcp: 0.65 });
    expect(shown.links.map((l) => l.id).sort()).toEqual([
      "owner.OwnerController -> owner.Owner",
      "owner.OwnerController -> owner.OwnerRepository",
      "owner.OwnerController -> pet",
      "owner2 -> owner.Owner",
    ]);
    const classes = (v: ReturnType<typeof containerView>) => v.nodes.filter((n) => n.kind === "class").map((n) => n.id);
    expect(classes(shown)).toEqual(["owner.Lonely", "owner.Owner", "owner.OwnerController", "owner.OwnerRepository"]);
    expect(classes(containerView(scope, "owner", { minIcp: 0.65, includeIsolated: false }))).toEqual([
      "owner.Owner",
      "owner.OwnerController",
      "owner.OwnerRepository",
    ]);
  });

  test("showCycles marks links between cycle packages; off means no link is marked", () => {
    const cyc = buildScope(
      bundleOf(GRAPH, {
        audit: makeAudit({
          hotspotDigest: DIGEST,
          hotspots: [{ type: "PACKAGE_CYCLE", members: [`${P}.owner`, `${P}.pet`] }],
        }),
      }),
    );
    const on = containerView(cyc, "");
    expect(on.links.find((l) => l.id === "owner -> pet")!.cycle).toBe(true);
    expect(on.links.find((l) => l.id === "pet -> owner")!.cycle).toBe(true);
    expect(on.links.find((l) => l.id === "owner2 -> owner")!.cycle).toBe(false);
    expect(on.nodes.find((n) => n.id === "owner")!.inCycle).toBe(true);
    expect(on.nodes.find((n) => n.id === "owner2")!.inCycle).toBe(false);
    const off = containerView(cyc, "", { showCycles: false });
    expect(off.links.every((l) => !l.cycle)).toBe(true);
  });

  test("same input gives the same node and link order, whatever the input edge order", () => {
    const a = containerView(scope, "owner");
    const b = containerView(buildScope(bundleOf([...GRAPH].reverse())), "owner");
    expect(b).toEqual(a);
  });
});

describe("egoView", () => {
  test("left is the classes that use the class, right the classes it uses; ICP descending with flags", () => {
    const v = egoView(scope, "owner.OwnerController");
    expect(v.flags).toEqual(["CROSSING"]);
    expect(v.servers.map((e) => [e.id, e.link.icp])).toEqual([
      ["pet.PetRepository", 0.9],
      ["owner.OwnerRepository", 0.8],
      ["owner.Owner", 0.7],
    ]);
    expect(v.servers[0]!.link).toMatchObject({ ca: 3, cm: 2, kinds: ["FIELD_TYPE"], cycle: false });
    expect(v.servers[0]!.pairAt).toBe("e:owner.OwnerController>pet.PetRepository");
    expect(v.clients.map((e) => e.id)).toEqual(["Main"]);
    expect(v.clientsHidden).toBe(0);
  });

  test("a nested class keeps its outer class in the label and sits in the outer class's package", () => {
    const outer = cls("pkg.Outer");
    const inner = cls("pkg.Outer.Inner");
    const user = cls("app.User");
    const sc = buildScope(bundleOf([edge(user, inner, 0.6), edge(outer, inner, 0.5)]));
    const v = egoView(sc, "app.User");
    expect(v.label).toBe("User");
    expect(v.servers[0]).toMatchObject({ id: "pkg.Outer.Inner", label: "Outer.Inner", pkg: "pkg" });
    expect(egoView(sc, "pkg.Outer.Inner")).toMatchObject({ label: "Outer.Inner", pkg: "pkg" });
  });

  test("an empty side is an empty array, not an error", () => {
    const v = egoView(scope, "owner2.Other");
    expect(v.clients).toEqual([]);
    expect(v.servers.map((e) => e.id)).toEqual(["owner.Owner"]);
  });

  test("a side with more than the cap reports the hidden count", () => {
    const hub = cls("hub.Hub");
    const spokes = Array.from({ length: EGO_CAP + 1 }, (_, i) => cls(`spoke.S${String(i).padStart(2, "0")}`));
    const v = egoView(buildScope(bundleOf(spokes.map((s) => edge(hub, s, 0.5)))), "hub.Hub");
    expect(v.servers).toHaveLength(EGO_CAP);
    expect(v.serversHidden).toBe(1);
  });

  test("the minIcp filter removes sides below the threshold", () => {
    const v = egoView(scope, "owner.OwnerController", { minIcp: 0.75 });
    expect(v.servers.map((e) => e.id)).toEqual(["pet.PetRepository", "owner.OwnerRepository"]);
  });
});

describe("pairDetail", () => {
  test("null methods is not-loaded; loaded with no rows is loaded and empty", () => {
    const notLoaded = pairDetail(buildScope(bundleOf(GRAPH, { methods: null })), "owner.OwnerController", "owner.OwnerRepository");
    expect(notLoaded).toMatchObject({ status: "not-loaded", edge: { icp: 0.8 } });
    const empty = pairDetail(scope, "owner.OwnerController", "owner.OwnerRepository");
    expect(empty).toEqual({ status: "loaded", edge: expect.objectContaining({ icp: 0.8 }), groups: [], callSites: 0 });
  });

  test("rows are grouped by caller with absolute names in methodsFor, and counted as call sites", () => {
    const methods: MethodEdge[] = [
      { client: OC, server: OR, caller: "findOwner(Integer)", callee: "findById(Integer)" },
      { client: OC, server: OR, caller: "findOwner(Integer)", callee: "save(Owner)" },
      { client: OC, server: OR, caller: "<no-enclosing-callable>", callee: "findAll()" },
      { client: PC, server: OR, caller: "x()", callee: "y()" },
    ];
    const v = pairDetail(buildScope(bundleOf(GRAPH, { methods })), "owner.OwnerController", "owner.OwnerRepository");
    expect(v.status).toBe("loaded");
    if (v.status !== "loaded") return;
    expect(v.groups.map((g) => [g.label, g.callees])).toEqual([
      ["(outside any method)", ["findAll()"]],
      ["findOwner(Integer)", ["findById(Integer)", "save(Owner)"]],
    ]);
    expect(v.callSites).toBe(3);
  });

  test("a pair with no graph edge still reports its methods", () => {
    const v = pairDetail(scope, "owner2.Other", "pet.Pet");
    expect(v).toMatchObject({ status: "loaded", edge: null, groups: [] });
  });
});

describe("parseAt / formatAt", () => {
  const canonical = [
    "",
    "p:owner",
    "p:owner.web",
    "p:owner2",
    "c:owner.Owner",
    "c:Main",
    "e:owner.OwnerController>owner.OwnerRepository",
  ];

  test("round trip for canonical strings", () => {
    for (const at of canonical) expect(formatAt(parseAt(scope, at))).toBe(at);
  });

  test("malformed or unknown input resolves to root without throwing", () => {
    const bad = [null, undefined, "", "x", "zz:owner", "p:", "p:ow", "p:owner.nope", "p:owner.Owner", "c:", "c:owner", "c:nope", "e:owner.OwnerController", "e:owner.OwnerController>nope", "e:>", "p:../../etc"];
    for (const at of bad) expect(parseAt(scope, at)).toEqual(ROOT_LEVEL);
    expect(formatAt(parseAt(scope, "p:"))).toBe("");
  });

  test("package ids match whole segments: p:owner is the owner package, p:owner2 is its own package", () => {
    expect(parseAt(scope, "p:owner")).toEqual({ kind: "package", pkg: "owner" });
    expect(parseAt(scope, "p:owner2")).toEqual({ kind: "package", pkg: "owner2" });
    expect(parseAt(scope, "p:own")).toEqual(ROOT_LEVEL);
  });

  test("a pair with an unknown class resolves to root, a pair of known classes parses", () => {
    expect(parseAt(scope, "e:owner.OwnerController>owner.OwnerRepository")).toEqual({
      kind: "pair",
      client: "owner.OwnerController",
      server: "owner.OwnerRepository",
    });
  });
});

describe("navigation helpers", () => {
  test("upOf walks pair -> class -> package -> parent package -> root, and root stays root", () => {
    const pair = parseAt(scope, "e:owner.OwnerController>owner.OwnerRepository");
    const chain: string[] = [];
    let level = pair;
    for (let i = 0; i < 6; i++) {
      chain.push(formatAt(level));
      level = upOf(scope, level);
    }
    expect(chain).toEqual([
      "e:owner.OwnerController>owner.OwnerRepository",
      "c:owner.OwnerController",
      "p:owner",
      "",
      "",
      "",
    ]);
    expect(formatAt(upOf(scope, parseAt(scope, "p:owner.web")))).toBe("p:owner");
    expect(formatAt(upOf(scope, parseAt(scope, "c:Main")))).toBe("");
  });

  test("depthOf counts package segments, then class and pair levels below them", () => {
    expect(depthOf(scope, ROOT_LEVEL)).toBe(0);
    expect(depthOf(scope, parseAt(scope, "p:owner"))).toBe(1);
    expect(depthOf(scope, parseAt(scope, "p:owner.web"))).toBe(2);
    expect(depthOf(scope, parseAt(scope, "c:owner.web.OwnerForm"))).toBe(3);
    expect(depthOf(scope, parseAt(scope, "e:owner.OwnerController>owner.OwnerRepository"))).toBe(3);
  });

  test("crumbs run from the root to the level, each with its at", () => {
    const crumbs = crumbsOf(scope, parseAt(scope, "e:owner.OwnerController>owner.OwnerRepository"));
    expect(crumbs).toEqual([
      { label: P, at: "" },
      { label: "owner", at: "p:owner" },
      { label: "OwnerController", at: "c:owner.OwnerController" },
      { label: "OwnerRepository", at: "e:owner.OwnerController>owner.OwnerRepository" },
    ]);
    expect(crumbsOf(scope, ROOT_LEVEL)).toEqual([{ label: P, at: "" }]);
  });

  test("findClasses matches FQNs case-insensitively, returns c: targets, and caps at 20", () => {
    expect(findClasses(scope, "  OwnerRep ")).toEqual([
      { id: "owner.OwnerRepository", fqn: OR, at: "c:owner.OwnerRepository" },
    ]);
    expect(findClasses(scope, "   ")).toEqual([]);
    const many = buildScope(bundleOf(Array.from({ length: 25 }, (_, i) => edge(cls(`items.Item${i}`), O, 0.5))));
    expect(findClasses(many, "item")).toHaveLength(20);
  });
});

describe("real HikariCP fixture", () => {
  const bundle: Bundle = {
    audit: parseAuditJson(JSON.parse(readFixture("audit.json"))),
    report: parseReportJson(JSON.parse(readFixture("report.json"))),
    ranking: null,
    advice: null,
    graph: parseJsonl<GraphEdge>(readFixture("graph.jsonl")),
    methods: parseJsonl<MethodEdge>(readFixture("methods.jsonl")),
  };
  const real = buildScope(bundle);
  const usesCount = bundle.graph.filter((e) => e.uses).length;

  test("root is the HikariCP package and nested classes do not become packages", () => {
    expect(real.root).toBe("com.zaxxer.hikari");
    expect(Array.from(real.packages).filter((p) => real.known.has(p))).toEqual([]);
  });

  test("the root view accounts for every uses edge: in a shown link, inside a node, or behind the cap", () => {
    const v = containerView(real, "");
    expect(v.totalLinks).toBe(45);
    expect(v.links).toHaveLength(MAX_LINKS);
    expect(v.hiddenLinks).toBe(5);
    const inLinks = v.links.reduce((n, l) => n + l.pairs.length, 0);
    const inside = v.nodes.reduce((n, node) => n + node.insidePairs, 0);
    expect(inLinks + inside).toBeLessThanOrEqual(usesCount);
    expect(inLinks + inside).toBeGreaterThan(0);
    expect(v.stats.inside).toBe(usesCount);
  });

  test("the pool view shows only pool classes as members and marks everything else as satellites", () => {
    const v = containerView(real, "pool");
    const members = v.nodes.filter((n) => n.kind !== "satellite");
    expect(members.length).toBeGreaterThan(0);
    expect(members.every((n) => n.id.startsWith("pool."))).toBe(true);
    expect(v.nodes.some((n) => n.kind === "satellite")).toBe(true);
    expect(v.stats.classes).toBe(real.classes.filter((c) => c.startsWith("pool.")).length);
  });

  test("the ego view of HikariPool carries its digest flags and sorts sides by ICP", () => {
    const v = egoView(real, "pool.HikariPool");
    expect(v.flags.length).toBeGreaterThan(0);
    const icps = v.servers.map((e) => e.link.icp);
    expect(icps).toEqual([...icps].sort((a, b) => b - a));
  });

  test("a loaded call-site pair in the fixture resolves to its method groups", () => {
    const v = pairDetail(real, "pool.TestConnections", "HikariConfig");
    expect(v.status).toBe("loaded");
    if (v.status === "loaded") expect(v.callSites).toBeGreaterThan(0);
  });
});

describe("single-child package chains", () => {
  // Default-package Main keeps the common root empty, so org -> acme -> app is a pass-through chain.
  const A = "org.acme.app.alpha.Alpha";
  const B = "org.acme.app.beta.Beta";
  const chain = buildScope(bundleOf([edge(A, B, 0.5), edge("Main", A, 0.2)]));

  test("a root package node is labelled with the whole chain and drills to the branching package", () => {
    const org = containerView(chain, "").nodes.find((n) => n.id === "org");
    expect(org?.label).toBe("org.acme.app");
    expect(org?.at).toBe("p:org.acme.app");
  });

  test("parseAt lands on the branching package, and upOf skips the chain back to the root", () => {
    const level = parseAt(chain, "p:org");
    expect(formatAt(level)).toBe("p:org.acme.app");
    expect(formatAt(upOf(chain, level))).toBe("");
  });

  test("breadcrumbs show the chain as one crumb, then the subpackage", () => {
    const crumbs = crumbsOf(chain, parseAt(chain, "p:org.acme.app.alpha"));
    expect(crumbs.map((c) => c.label)).toEqual(["(default package)", "org.acme.app", "alpha"]);
  });
});
