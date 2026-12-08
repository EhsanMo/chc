import type { RankingRow } from "../types/contract.gen.js";
import { classOf, packageOf } from "./aggregations.js";
import type { ColumnMeta } from "./columnPicker.js";
import { sig } from "./pairMetrics.js";

export const PAGE_SIZE = 15;

/** The six fixed columns, shown by default, in table order. */
export const RANKING_DEFAULT_KEYS: readonly string[] = ["rank", "client", "server", "score", "withinClientRank", "clientPairs"];

/** Client and Server are the links to pair detail, so they are never hidden and not in the picker. */
export const ALWAYS_SHOWN: readonly string[] = ["client", "server"];

export interface RankingColumn extends ColumnMeta {
  numeric: boolean;
}

const FIXED_COLUMNS: RankingColumn[] = [
  { key: "rank", label: "Rank", group: "Ranking", numeric: true },
  { key: "client", label: "Client", group: "Ranking", numeric: false },
  { key: "server", label: "Server", group: "Ranking", numeric: false },
  { key: "score", label: "Score", group: "Ranking", numeric: true },
  { key: "withinClientRank", label: "Within-client rank", group: "Ranking", numeric: true },
  { key: "clientPairs", label: "Client pairs", group: "Ranking", numeric: true },
];

export type MetricField = "raw" | "percentile";

export function metricKey(name: string, field: MetricField): string {
  return `metric:${name}:${field}`;
}

/** The metric name and field a column key stands for, or null for a fixed column. */
export function parseMetricKey(key: string): { name: string; field: MetricField } | null {
  const m = /^metric:(.+):(raw|percentile)$/.exec(key);
  return m ? { name: m[1]!, field: m[2] as MetricField } : null;
}

/** Metric names found in any row, sorted. */
export function metricNamesOf(rows: RankingRow[]): string[] {
  const set = new Set<string>();
  for (const r of rows) for (const name of Object.keys(r.metrics)) set.add(name);
  return [...set].sort();
}

/** The fixed columns in table order, then a raw and a percentile column for each metric name. */
export function rankingColumns(rows: RankingRow[]): RankingColumn[] {
  const metrics = metricNamesOf(rows).flatMap((name): RankingColumn[] => [
    { key: metricKey(name, "raw"), label: `${name} (raw)`, group: "Metrics", numeric: true },
    { key: metricKey(name, "percentile"), label: `${name} (percentile)`, group: "Metrics", numeric: true },
  ]);
  return [...FIXED_COLUMNS, ...metrics];
}

/** Raw value: an integer as is, anything else to four significant digits. */
export function formatMetricRaw(v: number | null): string {
  if (v === null) return "—";
  return Number.isInteger(v) ? String(v) : sig(v);
}

export function formatMetricPercentile(v: number | null): string {
  return v === null ? "—" : v.toFixed(3);
}

/** Text of a metric column for one row; a row without that metric shows a dash. */
export function metricCellText(row: RankingRow, key: string): string {
  const m = parseMetricKey(key);
  if (!m) return "";
  const v = row.metrics[m.name]?.[m.field] ?? null;
  return m.field === "raw" ? formatMetricRaw(v) : formatMetricPercentile(v);
}

export type SortKey = "rank" | "client" | "server" | "score";
export type SortDir = "asc" | "desc";

export interface RankFilters {
  /** Substring matched against client or server, case-insensitive. Blank matches everything. */
  text: string;
  /** Rows with a score below this are dropped; a null score counts as 0. Null means no minimum. */
  minScore: number | null;
  /** Package a row must touch as client or server. Empty means all packages. */
  pkg: string;
}

/** The min-score box value: blank or non-numeric means no minimum. */
export function parseMinScore(raw: string): number | null {
  if (raw.trim() === "") return null;
  const n = Number(raw);
  return Number.isFinite(n) ? n : null;
}

/** Distinct non-empty packages of every client and server, sorted. */
export function packagesOf(rows: RankingRow[]): string[] {
  const set = new Set<string>();
  for (const r of rows) {
    for (const fqn of [r.client, r.server]) {
      const pkg = packageOf(fqn);
      if (pkg) set.add(pkg);
    }
  }
  return [...set].sort();
}

export function filterRows(rows: RankingRow[], f: RankFilters): RankingRow[] {
  const q = f.text.trim().toLowerCase();
  return rows.filter((r) => {
    if (q && !r.client.toLowerCase().includes(q) && !r.server.toLowerCase().includes(q)) return false;
    if (f.minScore !== null && (r.score ?? 0) < f.minScore) return false;
    if (f.pkg && packageOf(r.client) !== f.pkg && packageOf(r.server) !== f.pkg) return false;
    return true;
  });
}

function cmpText(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

/** Returns a sorted copy. Client and server sort by the short class name the table shows, FQN as tiebreak; ties on everything fall back to pooled rank ascending. */
export function sortRows(rows: RankingRow[], key: SortKey, dir: SortDir): RankingRow[] {
  const sign = dir === "asc" ? 1 : -1;
  const compare = (a: RankingRow, b: RankingRow): number => {
    switch (key) {
      case "rank":
        return a.pooledRank - b.pooledRank;
      case "client":
        return cmpText(classOf(a.client), classOf(b.client)) || cmpText(a.client, b.client);
      case "server":
        return cmpText(classOf(a.server), classOf(b.server)) || cmpText(a.server, b.server);
      case "score":
        return (a.score ?? 0) - (b.score ?? 0);
    }
  };
  return [...rows].sort((a, b) => sign * compare(a, b) || a.pooledRank - b.pooledRank);
}

/** Clamps the page to the valid range and gives the 1-based bounds of the rows shown (0 and 0 when empty). */
export interface PageWindow {
  page: number;
  pageCount: number;
  /** 1-based bounds of the rows shown; 0 and 0 when there are none. */
  start: number;
  end: number;
  total: number;
}

export function pageWindow(total: number, page: number, size: number): PageWindow {
  const pageCount = Math.max(1, Math.ceil(total / size));
  const p = Math.min(Math.max(1, page), pageCount);
  const start = total === 0 ? 0 : (p - 1) * size + 1;
  const end = Math.min(p * size, total);
  return { page: p, pageCount, start, end, total };
}

/** Largest score in the rows, or 0 when there are none. */
export function maxScore(rows: RankingRow[]): number {
  let max = 0;
  for (const r of rows) if (r.score !== null && r.score > max) max = r.score;
  return max;
}

/** Bar width in percent of the largest score; 0 for a null score. */
export function scoreBarPct(score: number | null, max: number): number {
  if (score === null || max <= 0) return 0;
  return Math.max(0, Math.min(100, (score / max) * 100));
}

const FORMULA_START = /^[=+\-@\t\r]/;

/** One CSV cell: formula-leading text is neutralised with a single quote, then quoted if it needs it. Numbers cannot carry a formula, so they pass through. */
export function csvCell(value: string | number | null): string {
  if (value === null) return "";
  let s = String(value);
  if (typeof value === "string" && FORMULA_START.test(s)) s = `'${s}`;
  return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
}

export function toCsv(rows: RankingRow[]): string {
  const lines = ["client,server,score,pooledRank"];
  for (const r of rows) {
    lines.push([csvCell(r.client), csvCell(r.server), csvCell(r.score), csvCell(r.pooledRank)].join(","));
  }
  return lines.join("\r\n") + "\r\n";
}
