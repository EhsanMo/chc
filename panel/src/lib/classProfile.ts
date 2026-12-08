import type { AuditJson, IdcRow, SgcProfile, VolatilityRow } from "../types/contract.gen.js";

/** A client's IDC and SGC rows from audit.json, joined on clientFqn. A missing side is undefined. */
export interface ClientProfile {
  idc: IdcRow | undefined;
  sgc: SgcProfile | undefined;
}

/** One entry per client that has an IDC or an SGC row. */
export function clientProfiles(audit: AuditJson): Map<string, ClientProfile> {
  const profiles = new Map<string, ClientProfile>();
  const entry = (fqn: string): ClientProfile => {
    const existing = profiles.get(fqn);
    if (existing) return existing;
    const created: ClientProfile = { idc: undefined, sgc: undefined };
    profiles.set(fqn, created);
    return created;
  };
  for (const r of audit.idc) entry(r.clientFqn).idc = r;
  for (const s of audit.sgc) entry(s.clientFqn).sgc = s;
  return profiles;
}

/** What audit.json says about one class: its IDC and SGC as a client, and its interface volatility as a server. */
export interface ClassProfile {
  idc: IdcRow | undefined;
  sgc: SgcProfile | undefined;
  volatility: VolatilityRow | undefined;
}

export function classProfile(audit: AuditJson, fqn: string): ClassProfile {
  return {
    idc: audit.idc.find((r) => r.clientFqn === fqn),
    sgc: audit.sgc.find((s) => s.clientFqn === fqn),
    volatility: audit.volatility.find((v) => v.fqn === fqn),
  };
}

/** Three decimals, or an em dash for a missing value. */
export function fmt3(v: number | null | undefined): string {
  return v === null || v === undefined ? "—" : v.toFixed(3);
}
