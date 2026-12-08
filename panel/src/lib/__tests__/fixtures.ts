/// <reference types="node" />
import { readFileSync } from "node:fs";
import { join } from "node:path";
import type { Bundle } from "../../types/bundle.js";
import type { AuditJson, GraphEdge, ReportJson } from "../../types/contract.gen.js";
import { parseJsonl } from "../parseReport.js";

/** The real HikariCP output the contract is validated against (this file is panel/src/lib/__tests__). */
const FIXTURE_DIR = join(__dirname, "../../../../contract/fixtures/hikaricp");

export function readFixture(name: string): string {
  return readFileSync(join(FIXTURE_DIR, name), "utf8");
}

const FIRST_EDGE = parseJsonl<GraphEdge>(readFixture("graph.jsonl"))[0]!;

/** A graph edge with the real field set (taken from the fixture), overridden as given. */
export function makeEdge(overrides: Partial<GraphEdge> = {}): GraphEdge {
  return { ...FIRST_EDGE, ...overrides };
}

export function makeAudit(overrides: Partial<AuditJson> = {}): AuditJson {
  const holdout = { cut: 0.7, cutTime: null, trainTransactions: 700, testTransactions: 300 };
  return {
    couplingFactor: 0.5,
    classMetrics: [],
    hotspots: [],
    patterns: [],
    scorecard: [],
    patternEffect: [],
    coccPairs: [],
    idc: [],
    sgc: [],
    volatility: [],
    idcPrior: { p0: null, alpha: null, alphaSource: "default" },
    scorecardHoldout: [],
    holdout,
    calibrationCard: { candidates: [], controls: [], status: "RANKED", rule: "rule", label: "label", holdout },
    hotspotDigest: [],
    ...overrides,
  };
}

export function makeReport(overrides: Partial<ReportJson> = {}): ReportJson {
  return {
    repoPath: "HikariCP",
    history: { inputCount: 10, survivingTransactions: 8, innerClassEntitiesExcluded: 0, dropCounts: {} },
    pairs: [],
    ...overrides,
  };
}

export function makeBundle(overrides: Partial<Bundle> = {}): Bundle {
  return { audit: makeAudit(), report: makeReport(), ranking: null, graph: [], methods: [], ...overrides };
}
