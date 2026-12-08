import type { GraphEdge, HotspotDigestEntry } from "../types/contract.gen.js";
import { packageOf } from "./aggregations.js";
import { knownClasses, packageOfClass } from "./graphModel.js";

/**
 * Hotspot severity from the number of DISTINCT flags on a hotspot digest entry:
 * 1 flag is Low, 2 is Medium, 3 or more is High. An entry with no flags is Low.
 */
export type Severity = "high" | "med" | "low";

export const SEVERITY_LABEL: Record<Severity, string> = { high: "High", med: "Medium", low: "Low" };

export function severityOf(entry: Pick<HotspotDigestEntry, "flags">): Severity {
  const distinct = new Set(entry.flags).size;
  if (distinct >= 3) return "high";
  if (distinct === 2) return "med";
  return "low";
}

export function severityCounts(digest: HotspotDigestEntry[]): Record<Severity, number> {
  const counts: Record<Severity, number> = { high: 0, med: 0, low: 0 };
  for (const entry of digest) counts[severityOf(entry)] += 1;
  return counts;
}

export const FLAG_LABEL: Record<HotspotDigestEntry["flags"][number], string> = {
  UNSTABLE_INTERFACE: "Unstable interface",
  MODULARITY_VIOLATION: "Modularity violation",
  CROSSING: "Crossing",
  CLIQUE: "Clique",
  PACKAGE_CYCLE: "Package cycle",
};

/** Path of a pair's detail page. */
export function pairPath(client: string, server: string): string {
  return `/packages/${encodeURIComponent(packageOf(client))}/classes/${encodeURIComponent(client)}/pairs/${encodeURIComponent(server)}`;
}

/** The longest package prefix shared by every package, segment by segment. "" when there is none. */
export function commonPackageRoot(packages: string[]): string {
  if (packages.length === 0) return "";
  let root = packages[0]!.split(".");
  for (const pkg of packages.slice(1)) {
    const segments = pkg.split(".");
    let n = 0;
    while (n < root.length && n < segments.length && root[n] === segments[n]) n += 1;
    root = root.slice(0, n);
  }
  return root.join(".");
}

/** The first package segment below the common root. A class directly in the root is "(root)". */
export function topPackage(pkg: string, root: string): string {
  const rel = root === "" ? pkg : pkg === root ? "" : pkg.slice(root.length + 1);
  return rel === "" ? "(root)" : rel.split(".")[0]!;
}

export interface PackageMatrix {
  /** The busiest packages, most cross-package class pairs first, at most `limit`. */
  packages: string[];
  /** counts[i][j]: graph edges whose client is in packages[i] and whose server is in packages[j]. */
  counts: number[][];
  /** Largest off-diagonal count, for scaling the heat. 0 when there are no cross-package edges. */
  max: number;
  /** Distinct top-level packages before the cap. */
  total: number;
}

/**
 * Aggregates class-pair edges into top-level-package by top-level-package counts. Only `uses` edges count.
 * Classes resolve as graphDrill resolves them, so a nested class sits in its outer class's package. Edges
 * inside one package are not cross-package coupling, so they are left out; the diagonal is always 0.
 */
export function buildPackageMatrix(
  edges: Pick<GraphEdge, "client" | "server" | "uses">[],
  limit = 10,
  classFqns: string[] = [],
): PackageMatrix {
  const known = knownClasses(edges, classFqns);
  const pkgOf = (fqn: string): string => packageOfClass(fqn, known);
  const root = commonPackageRoot(Array.from(known, pkgOf));
  const cross: [string, string][] = [];
  for (const e of edges) {
    if (!e.uses) continue;
    const from = topPackage(pkgOf(e.client), root);
    const to = topPackage(pkgOf(e.server), root);
    if (from !== to) cross.push([from, to]);
  }

  const degree = new Map<string, number>();
  for (const [from, to] of cross) {
    degree.set(from, (degree.get(from) ?? 0) + 1);
    degree.set(to, (degree.get(to) ?? 0) + 1);
  }
  const packages = [...degree.entries()]
    .sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0))
    .slice(0, limit)
    .map(([name]) => name);

  const index = new Map(packages.map((name, i) => [name, i]));
  const counts = packages.map(() => packages.map(() => 0));
  for (const [from, to] of cross) {
    const i = index.get(from);
    const j = index.get(to);
    if (i !== undefined && j !== undefined) counts[i]![j]! += 1;
  }
  return { packages, counts, max: Math.max(0, ...counts.flat()), total: degree.size };
}

/** Score at or above which a pair is called out in the distribution. */
export const SCORE_HIGHLIGHT = 0.7;

export interface ScoreSplit {
  /** Rows that have a score. */
  scored: number;
  /** Scored rows at or above SCORE_HIGHLIGHT. */
  atOrAbove: number;
  /** True only when the threshold splits the scored rows (some below it, some at or above). */
  highlight: boolean;
}

export function scoreSplit(scores: number[]): ScoreSplit {
  const atOrAbove = scores.filter((s) => s >= SCORE_HIGHLIGHT).length;
  return { scored: scores.length, atOrAbove, highlight: atOrAbove > 0 && atOrAbove < scores.length };
}

/** Pair counts per equal-width score bin over [0, 1]. Scores outside the range are clamped into the end bins. */
export function scoreBins(scores: number[], binCount = 10): number[] {
  const bins = new Array<number>(binCount).fill(0);
  for (const s of scores) {
    const i = Math.min(binCount - 1, Math.max(0, Math.floor(s * binCount)));
    bins[i] = bins[i]! + 1;
  }
  return bins;
}

/** First bin whose lower edge is at or above SCORE_HIGHLIGHT. */
export function highlightFromBin(binCount = 10): number {
  return Math.round(SCORE_HIGHLIGHT * binCount);
}

/** The run fields the sibling-run helpers need. Job satisfies this. */
export interface RunRef {
  id: string;
  createdAt: string;
  finishedAt: string | null;
}

export interface RunPoint {
  id: string;
  label: string;
  factor: number;
}

export function runLabel(run: RunRef): string {
  const when = new Date(run.finishedAt ?? run.createdAt);
  return Number.isNaN(when.getTime()) ? run.id : when.toLocaleDateString("en-US", { month: "short", day: "numeric" });
}

/** Runs that have a loaded factor, oldest first. `runs` arrives newest first. */
export function runSeries(runs: RunRef[], factors: ReadonlyMap<string, number>): RunPoint[] {
  const points: RunPoint[] = [];
  for (const run of [...runs].reverse()) {
    const factor = factors.get(run.id);
    if (factor !== undefined) points.push({ id: run.id, label: runLabel(run), factor });
  }
  return points;
}

/**
 * Change of the current factor against the next older run in `runs`. Null when the current run is not
 * listed, has no older run, or that run's factor did not load.
 */
export function deltaVsPrevious(
  runs: RunRef[],
  currentId: string | null,
  factors: ReadonlyMap<string, number>,
  current: number,
): { delta: number; previousLabel: string } | null {
  if (currentId === null) return null;
  const i = runs.findIndex((r) => r.id === currentId);
  const previous = i >= 0 ? runs[i + 1] : undefined;
  if (previous === undefined) return null;
  const factor = factors.get(previous.id);
  if (factor === undefined) return null;
  return { delta: current - factor, previousLabel: runLabel(previous) };
}
