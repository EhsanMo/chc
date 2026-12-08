import { describe, expect, test } from "vitest";
import {
  buildPackageMatrix,
  commonPackageRoot,
  deltaVsPrevious,
  highlightFromBin,
  pairPath,
  runSeries,
  scoreBins,
  scoreSplit,
  severityCounts,
  severityOf,
  topPackage,
  type RunRef,
} from "../overviewModel.js";
import type { HotspotDigestEntry } from "../../types/contract.gen.js";
import { makeEdge } from "./fixtures.js";

describe("severityOf", () => {
  test("counts distinct flags: 1 Low, 2 Medium, 3 or more High", () => {
    expect(severityOf({ flags: ["CROSSING"] })).toBe("low");
    expect(severityOf({ flags: ["CROSSING", "CLIQUE"] })).toBe("med");
    expect(severityOf({ flags: ["CROSSING", "CLIQUE", "PACKAGE_CYCLE"] })).toBe("high");
    expect(severityOf({ flags: ["CROSSING", "CROSSING", "CLIQUE"] })).toBe("med");
  });

  test("an entry with no flags is Low", () => {
    expect(severityOf({ flags: [] })).toBe("low");
  });

  test("severityCounts tallies a digest by severity", () => {
    const digest: HotspotDigestEntry[] = [
      { entity: "a.A", flags: ["CROSSING"], findingCount: 1, coChangeSupport: null, structuralDependents: null },
      { entity: "a.B", flags: ["CROSSING", "CLIQUE"], findingCount: 2, coChangeSupport: null, structuralDependents: null },
      { entity: "a.C", flags: ["CROSSING", "CLIQUE", "PACKAGE_CYCLE"], findingCount: 3, coChangeSupport: null, structuralDependents: null },
      { entity: "a.D", flags: ["CLIQUE"], findingCount: 1, coChangeSupport: null, structuralDependents: null },
    ];
    expect(severityCounts(digest)).toEqual({ high: 1, med: 1, low: 2 });
  });
});

describe("package root and top-level package", () => {
  test("the common root is the longest shared segment prefix", () => {
    expect(commonPackageRoot(["com.zaxxer.hikari.pool", "com.zaxxer.hikari.util", "com.zaxxer.hikari"])).toBe("com.zaxxer.hikari");
    expect(commonPackageRoot(["com.a.x", "com.b.x"])).toBe("com");
    expect(commonPackageRoot(["a.b", "c.d"])).toBe("");
    expect(commonPackageRoot([])).toBe("");
  });

  test("topPackage takes the first segment below the root and labels the root itself", () => {
    expect(topPackage("com.zaxxer.hikari.pool.sub", "com.zaxxer.hikari")).toBe("pool");
    expect(topPackage("com.zaxxer.hikari", "com.zaxxer.hikari")).toBe("(root)");
    expect(topPackage("util", "")).toBe("util");
  });
});

describe("buildPackageMatrix", () => {
  const root = "org.app";
  const edge = (client: string, server: string) => makeEdge({ client: `${root}.${client}`, server: `${root}.${server}` });

  test("counts class pairs between top-level packages relative to the common root", () => {
    const matrix = buildPackageMatrix([
      edge("owner.A", "pet.B"),
      edge("owner.web.C", "pet.D"),
      edge("pet.E", "owner.F"),
      edge("owner.G", "owner.H"),
    ]);
    expect(matrix.packages).toEqual(["owner", "pet"]);
    expect(matrix.counts).toEqual([
      [0, 2],
      [1, 0],
    ]);
    expect(matrix.max).toBe(2);
    expect(matrix.total).toBe(2);
  });

  test("the diagonal stays zero: intra-package pairs are not counted", () => {
    const matrix = buildPackageMatrix([edge("owner.A", "owner.B")]);
    expect(matrix.packages).toEqual([]);
    expect(matrix.counts).toEqual([]);
    expect(matrix.max).toBe(0);
  });

  test("caps at the busiest packages and reports the total before the cap", () => {
    const names = ["a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l"];
    // "a" is the busiest: it appears in every edge. The others each appear in one edge.
    const edges = names.slice(1).map((n) => edge(`a.X${n}`, `${n}.Y`));
    const matrix = buildPackageMatrix(edges, 10);
    expect(matrix.total).toBe(12);
    expect(matrix.packages).toHaveLength(10);
    expect(matrix.packages[0]).toBe("a");
    expect(matrix.packages.slice(1)).toEqual(["b", "c", "d", "e", "f", "g", "h", "i", "j"]);
    expect(matrix.counts[0]!.reduce((s, n) => s + n, 0)).toBe(9);
  });

  test("a nested class counts under its outer class's package, not as a package of its own", () => {
    const matrix = buildPackageMatrix([
      edge("Foo", "pkgB.Baz"),
      edge("Foo.Bar", "pkgB.Baz"),
    ]);
    expect(matrix.packages).toEqual(["(root)", "pkgB"]);
    expect(matrix.counts).toEqual([
      [0, 2],
      [0, 0],
    ]);
    expect(matrix.total).toBe(2);
  });

  test("a class known only from the audit keeps a nested class out of a package of its own", () => {
    const matrix = buildPackageMatrix([edge("Foo.Bar", "pkgB.Baz")], 10, [`${root}.Foo`]);
    expect(matrix.packages).toEqual(["(root)", "pkgB"]);
    expect(buildPackageMatrix([edge("Foo.Bar", "pkgB.Baz")]).packages).toContain("Foo");
  });

  test("an edge with uses=false is not counted", () => {
    const matrix = buildPackageMatrix([edge("Foo", "pkgB.Baz"), { ...edge("pkgC.Qux", "pkgB.Baz"), uses: false }]);
    expect(matrix.packages).toEqual(["(root)", "pkgB"]);
    expect(matrix.total).toBe(2);
    expect(matrix.max).toBe(1);
  });

  test("no edges gives an empty matrix", () => {
    expect(buildPackageMatrix([])).toEqual({ packages: [], counts: [], max: 0, total: 0 });
  });
});

describe("pairPath", () => {
  test("encodes the package and both FQNs in the detail route", () => {
    expect(pairPath("com.example.pkg.Foo", "com.example.other.Bar")).toBe(
      "/packages/com.example.pkg/classes/com.example.pkg.Foo/pairs/com.example.other.Bar",
    );
  });
});

describe("sibling runs", () => {
  const runs: RunRef[] = [
    { id: "c", createdAt: "2026-11-11T12:00:00Z", finishedAt: "2026-11-11T12:00:00Z" },
    { id: "b", createdAt: "2026-11-08T12:00:00Z", finishedAt: "2026-11-08T12:00:00Z" },
    { id: "a", createdAt: "2026-09-30T12:00:00Z", finishedAt: null },
  ];

  test("runSeries is oldest first and skips runs without a factor", () => {
    const series = runSeries(runs, new Map([["c", 0.42], ["a", 0.51]]));
    expect(series.map((p) => p.id)).toEqual(["a", "c"]);
    expect(series.map((p) => p.factor)).toEqual([0.51, 0.42]);
  });

  test("deltaVsPrevious compares with the next older run", () => {
    const factors = new Map([["c", 0.42], ["b", 0.44], ["a", 0.51]]);
    const d = deltaVsPrevious(runs, "c", factors, 0.42);
    expect(d).not.toBeNull();
    expect(d!.delta).toBeCloseTo(-0.02, 10);
    expect(d!.previousLabel).toMatch(/Nov/);
  });

  test("deltaVsPrevious is null for the oldest run, an unknown run, or an unloaded previous factor", () => {
    const factors = new Map([["c", 0.42]]);
    expect(deltaVsPrevious(runs, "a", factors, 0.51)).toBeNull();
    expect(deltaVsPrevious(runs, "zzz", factors, 0.42)).toBeNull();
    expect(deltaVsPrevious(runs, null, factors, 0.42)).toBeNull();
    expect(deltaVsPrevious(runs, "c", factors, 0.42)).toBeNull();
  });
});

describe("score distribution", () => {
  test("bins 10 equal ranges and clamps out-of-range scores into the end bins", () => {
    const bins = scoreBins([0, 0.05, 0.5, 0.95, 1, -0.2, 1.5]);
    expect(bins).toHaveLength(10);
    expect(bins[0]).toBe(3);
    expect(bins[5]).toBe(1);
    expect(bins[9]).toBe(3);
  });

  test("the 0.7 threshold highlights bins from 0.7 upward", () => {
    expect(highlightFromBin(10)).toBe(7);
  });

  test("the threshold is meaningful only when it splits the scored rows", () => {
    expect(scoreSplit([0.1, 0.2, 0.8])).toEqual({ scored: 3, atOrAbove: 1, highlight: true });
    expect(scoreSplit([0.1, 0.2])).toEqual({ scored: 2, atOrAbove: 0, highlight: false });
    expect(scoreSplit([0.8, 0.9])).toEqual({ scored: 2, atOrAbove: 2, highlight: false });
    expect(scoreSplit([])).toEqual({ scored: 0, atOrAbove: 0, highlight: false });
  });
});
