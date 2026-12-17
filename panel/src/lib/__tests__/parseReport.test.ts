import { describe, it, expect } from "vitest";
import { parseAdviceJson, parseAuditJson, parseJsonl, parseRankingJson, parseReportJson, toNum } from "../parseReport.js";
import type { GraphEdge, MethodEdge } from "../../types/contract.gen.js";
import { makeAdvice, makeAudit, makeReport, readFixture } from "./fixtures.js";

describe("toNum", () => {
  it("passes real numbers through", () => {
    expect(toNum(0.25)).toBe(0.25);
  });

  it("maps the string forms of non-finite doubles", () => {
    expect(toNum("NaN")).toBeNaN();
    expect(toNum("Infinity")).toBe(Infinity);
    expect(toNum("-Infinity")).toBe(-Infinity);
  });
});

describe("parseJsonl", () => {
  it("parses one object per line and skips blank lines", () => {
    const text = [JSON.stringify({ a: 1 }), "", "   ", JSON.stringify({ a: 2 }), ""].join("\n");
    expect(parseJsonl<{ a: number }>(text)).toEqual([{ a: 1 }, { a: 2 }]);
  });

  it("accepts CRLF line endings and a trailing blank line", () => {
    const text = [JSON.stringify({ a: 1 }), JSON.stringify({ a: 2 }), ""].join("\r\n") + "\r\n";
    expect(parseJsonl<{ a: number }>(text)).toEqual([{ a: 1 }, { a: 2 }]);
  });

  it("returns an empty array for empty input", () => {
    expect(parseJsonl("")).toEqual([]);
  });

  it("reports the 1-based line number of a bad line", () => {
    const text = [JSON.stringify({ a: 1 }), "", "{broken"].join("\n");
    expect(() => parseJsonl(text)).toThrow("Invalid JSON on line 3");
  });
});

describe("parseAuditJson", () => {
  const valid = JSON.parse(JSON.stringify(makeAudit())) as Record<string, unknown>;

  it("parses a valid audit", () => {
    const result = parseAuditJson(valid);
    expect(result.couplingFactor).toBe(0.5);
    expect(result.calibrationCard.status).toBe("RANKED");
  });

  it("defaults a missing hotspotDigest to an empty array", () => {
    const { hotspotDigest: _, ...rest } = valid;
    expect(parseAuditJson(rest).hotspotDigest).toEqual([]);
  });

  it("tolerates a missing calibrationCard", () => {
    const { calibrationCard: _, ...rest } = valid;
    expect(parseAuditJson(rest).calibrationCard).toBeUndefined();
  });

  it("throws on non-object input", () => {
    expect(() => parseAuditJson(null)).toThrow("Expected object");
    expect(() => parseAuditJson("string")).toThrow("Expected object");
    expect(() => parseAuditJson([])).toThrow("Expected object");
  });

  it("throws on missing couplingFactor", () => {
    const { couplingFactor: _, ...rest } = valid;
    expect(() => parseAuditJson(rest)).toThrow("couplingFactor");
  });

  it.each([
    "classMetrics",
    "hotspots",
    "patterns",
    "scorecard",
    "patternEffect",
    "coccPairs",
    "idc",
    "sgc",
    "volatility",
  ])("throws when %s is not an array", (key) => {
    expect(() => parseAuditJson({ ...valid, [key]: "not array" })).toThrow(key);
  });

  it("throws on a card without a candidates array", () => {
    expect(() => parseAuditJson({ ...valid, calibrationCard: { controls: [] } })).toThrow("calibrationCard.candidates");
  });

  it("parses the real HikariCP audit.json", () => {
    const audit = parseAuditJson(JSON.parse(readFixture("audit.json")));
    expect(audit.classMetrics.length).toBeGreaterThan(0);
    expect(audit.patternEffect.length).toBe(10);
    expect(audit.hotspotDigest.length).toBe(94);
  });
});

describe("parseReportJson", () => {
  it("parses one object with repoPath, history and pairs", () => {
    expect(parseReportJson(makeReport()).pairs).toEqual([]);
  });

  it("throws when pairs is not an array", () => {
    expect(() => parseReportJson({ ...makeReport(), pairs: "x" })).toThrow("pairs");
  });

  it("parses the real HikariCP report.json", () => {
    const report = parseReportJson(JSON.parse(readFixture("report.json")));
    expect(report.pairs.length).toBe(323);
    const nanLift = report.pairs.filter((p) => Number.isNaN(toNum(p.lift)));
    expect(nanLift.length).toBe(48);
  });
});

describe("parseRankingJson", () => {
  it("accepts RANKED and REFUSED", () => {
    const ranked = { status: "RANKED", usedMetrics: [], clientLevelMetrics: [], rankLabels: { pooledRank: "", withinClientRank: "" }, rows: [] };
    expect(parseRankingJson(ranked).status).toBe("RANKED");
    expect(parseRankingJson({ ...ranked, status: "REFUSED" }).status).toBe("REFUSED");
  });

  it("rejects an unknown status", () => {
    expect(() => parseRankingJson({ status: "MAYBE", usedMetrics: [], rows: [] })).toThrow("RANKED or REFUSED");
  });

  it("parses the real HikariCP ranking.json", () => {
    const ranking = parseRankingJson(JSON.parse(readFixture("ranking.json")));
    expect(ranking.status).toBe("RANKED");
    expect(ranking.rows.length).toBe(323);
  });
});

describe("real HikariCP JSONL fixtures", () => {
  it("parses graph.jsonl and methods.jsonl", () => {
    const graph = parseJsonl<GraphEdge>(readFixture("graph.jsonl"));
    const methods = parseJsonl<MethodEdge>(readFixture("methods.jsonl"));
    expect(graph.length).toBe(323);
    expect(methods.length).toBe(1540);
    expect(graph[0]!.uses).toBe(true);
    expect(methods[0]!.caller).toBeTypeOf("string");
  });
});

describe("parseAdviceJson", () => {
  it("accepts an advice document", () => {
    const advice = makeAdvice();
    expect(parseAdviceJson(advice)).toEqual(advice);
  });

  it("rejects a document whose cards are not an array", () => {
    expect(() => parseAdviceJson({ repo: "r", predictiveMetrics: [], cards: {} })).toThrow(
      "Expected array for cards, got object",
    );
  });
});
