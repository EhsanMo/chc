import { describe, it, expect } from "vitest";
import { classOf, packageOf, pairView, rollupByClass, rollupByPackage, type PairView } from "../aggregations.js";
import { makeBundle, makeEdge, makeReport, makeAudit } from "./fixtures.js";

function makePair(overrides: Partial<PairView>): PairView {
  return { ...makeEdge({ client: "com.example.Client", server: "com.example.Server" }), cocc: 0.75, report: undefined, ranking: undefined, ...overrides };
}

describe("packageOf", () => {
  it("extracts package from a fully-qualified name", () => {
    expect(packageOf("com.example.MyClass")).toBe("com.example");
  });

  it("handles single-segment name", () => {
    expect(packageOf("MyClass")).toBe("");
  });
});

describe("classOf", () => {
  it("extracts class name from a fully-qualified name", () => {
    expect(classOf("com.example.MyClass")).toBe("MyClass");
  });

  it("handles single-segment name", () => {
    expect(classOf("MyClass")).toBe("MyClass");
  });
});

describe("pairView", () => {
  it("returns one view per graph edge, joined to cocc, report and ranking on (client, server)", () => {
    const bundle = makeBundle({
      audit: makeAudit({ coccPairs: [{ client: "A", server: "B", cocc: 0.9 }, { client: "A", server: "C", cocc: null }] }),
      report: makeReport({
        pairs: [{
          client: "A", server: "B", headlineWindow: "14d", clientMethodCount: 1, sumImplAlpha: 0, sumIfaceAlpha: 0,
          usedApiSurfaceSize: 1, implAccessRatio: 0, freqClient: 1, freqServer: 1, support: 4, p0: 0, expectedFp: 0,
          lift: "NaN", pValue: 0.5, windows: {},
        }],
      }),
      ranking: {
        status: "RANKED", usedMetrics: [], clientLevelMetrics: [], rankLabels: { pooledRank: "", withinClientRank: "" },
        rows: [{ client: "A", server: "B", score: 0.4, pooledRank: 3, withinClientRank: 1, clientPairs: 2, metrics: {} }],
      },
      graph: [makeEdge({ client: "A", server: "B" }), makeEdge({ client: "A", server: "C" }), makeEdge({ client: "A", server: "D" })],
    });

    const views = pairView(bundle);
    expect(views.map((v) => v.server)).toEqual(["B", "C", "D"]);
    expect(views[0]!.cocc).toBe(0.9);
    expect(views[0]!.report?.support).toBe(4);
    expect(views[0]!.ranking?.pooledRank).toBe(3);
    expect(views[1]!.cocc).toBe(0);
    expect(views[1]!.report).toBeUndefined();
    expect(views[1]!.ranking).toBeUndefined();
    expect(views[2]!.cocc).toBe(0);
  });

  it("leaves ranking undefined when ranking.json is absent", () => {
    const views = pairView(makeBundle({ graph: [makeEdge({ client: "A", server: "B" })] }));
    expect(views[0]!.ranking).toBeUndefined();
  });
});

describe("rollupByPackage", () => {
  it("groups pairs by client package", () => {
    const pairs = [
      makePair({ client: "com.example.A", icp: 10, cocc: 0.5, uses: true }),
      makePair({ client: "com.example.B", icp: 20, cocc: 0.8, uses: false }),
      makePair({ client: "com.other.C", icp: 5, cocc: 0.3, uses: true }),
    ];
    const result = rollupByPackage(pairs);
    expect(result.size).toBe(2);
    const ex = result.get("com.example")!;
    expect(ex.totalPairs).toBe(2);
    expect(ex.totalUses).toBe(1);
    expect(ex.avgIcp).toBe(15);
    expect(ex.avgCocc).toBeCloseTo(0.65);
    const other = result.get("com.other")!;
    expect(other.totalPairs).toBe(1);
    expect(other.totalUses).toBe(1);
  });

  it("returns empty map for empty input", () => {
    expect(rollupByPackage([]).size).toBe(0);
  });
});

describe("rollupByClass", () => {
  it("filters and aggregates by client within a package", () => {
    const pairs = [
      makePair({ client: "com.example.A", icp: 10, cocc: 0.5, uses: true }),
      makePair({ client: "com.example.A", icp: 20, cocc: 0.7, uses: true }),
      makePair({ client: "com.example.B", icp: 30, cocc: 0.9, uses: false }),
      makePair({ client: "com.other.C", icp: 5, cocc: 0.1, uses: true }),
    ];
    const result = rollupByClass(pairs, "com.example");
    expect(result.size).toBe(2);
    const a = result.get("com.example.A")!;
    expect(a.totalPairs).toBe(2);
    expect(a.totalUses).toBe(2);
    expect(a.avgIcp).toBe(15);
    expect(a.avgCocc).toBeCloseTo(0.6);
    const b = result.get("com.example.B")!;
    expect(b.totalPairs).toBe(1);
    expect(b.totalUses).toBe(0);
  });

  it("returns empty map when no clients match the package", () => {
    expect(rollupByClass([makePair({ client: "com.other.X" })], "com.example").size).toBe(0);
  });
});
