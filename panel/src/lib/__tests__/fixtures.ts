/// <reference types="node" />
import { readFileSync } from "node:fs";
import { join } from "node:path";
import type { Bundle } from "../../types/bundle.js";
import type { AdviceCard, AdviceJson, AuditJson, GraphEdge, ReportJson } from "../../types/contract.gen.js";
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
  return { audit: makeAudit(), report: makeReport(), ranking: null, advice: null, graph: [], methods: [], ...overrides };
}

/** One advice card with every evidence value set; overridden as given. */
export function makeAdviceCard(overrides: Partial<AdviceCard> = {}): AdviceCard {
  return {
    entity: "com.example.pkgA.Foo",
    kind: "class",
    diagnoses: [{ code: "GOD_CLASS", move: "Split the class along its responsibilities" }],
    evidence: {
      cbo: 12, rfc: 40, lcom: 970, wmc: 55, ca: 3, ce: 9, publicApiSurface: 14, vHat: 0.5123,
      idcNet: 0.25, outDegree: 4, percentiles: { lcom: 1, cbo: 0.8 },
    },
    hotspotFlags: [],
    balance: { strength: 0.97, volatility: 0.25, distance: 1, score: 0.249 },
    priority: 1,
    confidence: "high",
    ...overrides,
  };
}

export function makeAdvice(overrides: Partial<AdviceJson> = {}): AdviceJson {
  return { repo: "HikariCP", predictiveMetrics: ["cbo", "lcom"], cards: [makeAdviceCard()], ...overrides };
}
