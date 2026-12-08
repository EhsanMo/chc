import type { Bundle } from "../types/bundle.js";
import type { GraphEdge, PairScore, RankingRow } from "../types/contract.gen.js";

export interface PackageRollup {
  package: string;
  totalPairs: number;
  totalUses: number;
  avgIcp: number;
  avgCocc: number;
}

export interface ClassRollup {
  classFqn: string;
  totalPairs: number;
  totalUses: number;
  avgIcp: number;
  avgCocc: number;
}

/** One graph edge with its co-change score and the matching report and ranking rows, joined on (client, server). */
export interface PairView extends GraphEdge {
  /** Co-change score; 0 when audit.json has no coccPairs row for the pair. */
  cocc: number;
  report: PairScore | undefined;
  ranking: RankingRow | undefined;
}

function pairKey(client: string, server: string): string {
  return `${client}\t${server}`;
}

export function pairView(bundle: Bundle): PairView[] {
  const cocc = new Map(bundle.audit.coccPairs.map((c) => [pairKey(c.client, c.server), c.cocc ?? 0]));
  const report = new Map(bundle.report.pairs.map((p) => [pairKey(p.client, p.server), p]));
  const ranking = new Map((bundle.ranking?.rows ?? []).map((r) => [pairKey(r.client, r.server), r]));
  return bundle.graph.map((e) => {
    const k = pairKey(e.client, e.server);
    return { ...e, cocc: cocc.get(k) ?? 0, report: report.get(k), ranking: ranking.get(k) };
  });
}

export function packageOf(fqn: string): string {
  const idx = fqn.lastIndexOf(".");
  return idx === -1 ? "" : fqn.slice(0, idx);
}

export function classOf(fqn: string): string {
  const idx = fqn.lastIndexOf(".");
  return idx === -1 ? fqn : fqn.slice(idx + 1);
}

export function rollupByPackage(pairs: PairView[]): Map<string, PackageRollup> {
  const map = new Map<string, PackageRollup>();
  for (const p of pairs) {
    const pkg = packageOf(p.client);
    const existing = map.get(pkg);
    if (existing) {
      existing.totalPairs += 1;
      existing.totalUses += p.uses ? 1 : 0;
      existing.avgIcp = (existing.avgIcp * (existing.totalPairs - 1) + p.icp) / existing.totalPairs;
      existing.avgCocc = (existing.avgCocc * (existing.totalPairs - 1) + p.cocc) / existing.totalPairs;
    } else {
      map.set(pkg, {
        package: pkg,
        totalPairs: 1,
        totalUses: p.uses ? 1 : 0,
        avgIcp: p.icp,
        avgCocc: p.cocc,
      });
    }
  }
  return map;
}

export function rollupByClass(pairs: PairView[], packageName: string): Map<string, ClassRollup> {
  const map = new Map<string, ClassRollup>();
  for (const p of pairs) {
    if (packageOf(p.client) !== packageName) continue;
    const fqn = p.client;
    const existing = map.get(fqn);
    if (existing) {
      existing.totalPairs += 1;
      existing.totalUses += p.uses ? 1 : 0;
      existing.avgIcp = (existing.avgIcp * (existing.totalPairs - 1) + p.icp) / existing.totalPairs;
      existing.avgCocc = (existing.avgCocc * (existing.totalPairs - 1) + p.cocc) / existing.totalPairs;
    } else {
      map.set(fqn, {
        classFqn: fqn,
        totalPairs: 1,
        totalUses: p.uses ? 1 : 0,
        avgIcp: p.icp,
        avgCocc: p.cocc,
      });
    }
  }
  return map;
}
