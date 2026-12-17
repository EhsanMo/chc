import type { AdviceJson, AuditJson, Num, RankingJson, ReportJson } from "../types/contract.gen.js";

/** Maps a contract `num` to a number. Jackson writes NaN and ±Infinity as the strings "NaN", "Infinity", "-Infinity". */
export function toNum(n: Num): number {
  return typeof n === "number" ? n : Number(n);
}

function assertObject(val: unknown, field: string): asserts val is Record<string, unknown> {
  if (val === null || typeof val !== "object" || Array.isArray(val)) {
    throw new Error(`Expected object for ${field}, got ${val === null ? "null" : Array.isArray(val) ? "array" : typeof val}`);
  }
}

function assertArray(val: unknown, field: string): asserts val is unknown[] {
  if (!Array.isArray(val)) {
    throw new Error(`Expected array for ${field}, got ${typeof val}`);
  }
}

/** Parses JSON Lines (graph.jsonl, methods.jsonl). Blank lines are skipped; errors name the 1-based line. */
export function parseJsonl<T>(text: string): T[] {
  const out: T[] = [];
  const lines = text.split("\n");
  for (let i = 0; i < lines.length; i++) {
    const trimmed = lines[i]!.trim();
    if (trimmed === "") continue;
    try {
      out.push(JSON.parse(trimmed) as T);
    } catch {
      throw new Error(`Invalid JSON on line ${i + 1}: ${trimmed.slice(0, 80)}`);
    }
  }
  return out;
}

const AUDIT_ARRAYS = [
  "classMetrics",
  "hotspots",
  "patterns",
  "scorecard",
  "patternEffect",
  "coccPairs",
  "idc",
  "sgc",
  "volatility",
] as const;

export function parseAuditJson(json: unknown): AuditJson {
  assertObject(json, "audit.json root");
  if (typeof json.couplingFactor !== "number" && typeof json.couplingFactor !== "string") {
    throw new Error(`Expected number or string for couplingFactor, got ${typeof json.couplingFactor}`);
  }
  for (const key of AUDIT_ARRAYS) assertArray(json[key], key);
  // Absent in audits written before hotspot digests existed.
  const hotspotDigest = json.hotspotDigest ?? [];
  assertArray(hotspotDigest, "hotspotDigest");
  // Absent in audits written before this field existed. Pages must handle undefined.
  if (json.calibrationCard !== undefined) {
    assertObject(json.calibrationCard, "calibrationCard");
    assertArray(json.calibrationCard.candidates, "calibrationCard.candidates");
    assertArray(json.calibrationCard.controls, "calibrationCard.controls");
  }
  // Only the top level is checked; the contract schemas cover the rest (`npm run contract:check`).
  return { ...json, hotspotDigest } as unknown as AuditJson;
}

export function parseReportJson(json: unknown): ReportJson {
  assertObject(json, "report.json root");
  if (typeof json.repoPath !== "string") {
    throw new Error(`Expected string for repoPath, got ${typeof json.repoPath}`);
  }
  assertObject(json.history, "history");
  assertArray(json.pairs, "pairs");
  return json as unknown as ReportJson;
}

export function parseRankingJson(json: unknown): RankingJson {
  assertObject(json, "ranking.json root");
  if (json.status !== "RANKED" && json.status !== "REFUSED") {
    throw new Error(`Expected RANKED or REFUSED for status, got ${String(json.status)}`);
  }
  assertArray(json.usedMetrics, "usedMetrics");
  assertArray(json.rows, "rows");
  return json as unknown as RankingJson;
}

export function parseAdviceJson(json: unknown): AdviceJson {
  assertObject(json, "advice.json root");
  assertArray(json.predictiveMetrics, "predictiveMetrics");
  assertArray(json.cards, "cards");
  return json as unknown as AdviceJson;
}
