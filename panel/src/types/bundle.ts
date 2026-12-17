import type { AdviceJson, AuditJson, GraphEdge, MethodEdge, RankingJson, ReportJson } from "./contract.gen.js";

/** Everything the panel shows, read from one `chc audit -o DIR` output directory. */
export interface Bundle {
  audit: AuditJson;
  report: ReportJson;
  /** Absent when ranking.json was not loaded. */
  ranking: RankingJson | null;
  /** Null when advice.json is not available (runs analysed before advice existed, or no file loaded). */
  advice: AdviceJson | null;
  graph: GraphEdge[];
  /** Null when methods.jsonl was not provided; an empty array means it was loaded and recorded no call sites. */
  methods: MethodEdge[] | null;
}
