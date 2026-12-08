import type { Num, Verdict } from "../types/contract.gen.js";

/** Rows per page on every Metrics table. */
export const METRICS_PAGE_SIZE = 20;

export type SortDir = "asc" | "desc";
export interface SortState<K extends string> {
  key: K;
  dir: SortDir;
}
export type Tone = "high" | "med" | "ok";

/** The active column flips direction; a new column starts descending, as the Metrics tables always have. */
export function nextSort<K extends string>(current: SortState<K>, key: K): SortState<K> {
  return current.key === key ? { key, dir: current.dir === "desc" ? "asc" : "desc" } : { key, dir: "desc" };
}

function isMissing(v: string | number | null): boolean {
  return v === null || (typeof v === "number" && !Number.isFinite(v));
}

/** Returns a sorted copy. Null and non-finite values sort last in either direction; ties keep input order. */
export function sortBy<T>(rows: readonly T[], value: (row: T) => string | number | null, dir: SortDir): T[] {
  const sign = dir === "asc" ? 1 : -1;
  return [...rows].sort((a, b) => {
    const va = value(a);
    const vb = value(b);
    const ma = isMissing(va);
    const mb = isMissing(vb);
    if (ma || mb) return ma === mb ? 0 : ma ? 1 : -1;
    if (typeof va === "number" && typeof vb === "number") return sign * (va - vb);
    const sa = String(va);
    const sb = String(vb);
    return sign * (sa < sb ? -1 : sa > sb ? 1 : 0);
  });
}

export function pageRows<T>(rows: readonly T[], win: { page: number }): T[] {
  return rows.slice((win.page - 1) * METRICS_PAGE_SIZE, win.page * METRICS_PAGE_SIZE);
}

/** A finite number, or null for a non-finite string form ("NaN", "Infinity") or null. */
export function numOrNull(n: Num | null): number | null {
  const v = typeof n === "number" ? n : n === null ? NaN : Number(n);
  return Number.isFinite(v) ? v : null;
}

/** Largest finite value, or 0 when there is none. */
export function maxOf(values: readonly (number | null)[]): number {
  let max = 0;
  for (const v of values) if (v !== null && Number.isFinite(v) && v > max) max = v;
  return max;
}

/** Bar fill in percent of max, clamped to 0..100; 0 for a missing value or a non-positive max. */
export function barPct(value: number | null, max: number): number {
  if (value === null || !Number.isFinite(value) || !(max > 0)) return 0;
  return Math.min(100, Math.max(0, (value / max) * 100));
}

/** AUC bar: the scale starts at 0.5, which is chance, and ends at 1. */
export function chanceBarPct(auc: number | null): number {
  return barPct(auc === null ? null : auc - 0.5, 0.5);
}

/** Bar colour by share of the largest value: above 80% high, above 50% med, otherwise ok. */
export function shareTone(value: number | null, max: number): Tone {
  const ratio = value !== null && max > 0 ? value / max : 0;
  return ratio > 0.8 ? "high" : ratio > 0.5 ? "med" : "ok";
}

/** Verdict tag colour: a predictive measure is ok, a size-confounded one is med, the rest are low. */
export function verdictTone(v: Verdict): "ok" | "med" | "low" {
  return v === "PREDICTIVE" ? "ok" : v === "SIZE_CONFOUNDED" ? "med" : "low";
}
