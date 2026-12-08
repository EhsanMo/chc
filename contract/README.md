# CLI ↔ panel contract

This directory is the single source of truth for what the panel may show. A screen exists only if
every value it shows is a field below, or a declared derivation of fields below. A screen with no
field behind it is not built.

Why: the panel drifted from the CLI (`panel/README.md` §Status). Panels designed from the code, or
in a design tool, invented screens that no CLI output backs. This contract prevents both.

## 1. The contract

| file | produced by | schema | Java writer |
|---|---|---|---|
| `audit.json` | `chc audit -o DIR ROOT` | `schema/audit.schema.json` | `chc.report.AuditJsonWriter` |
| `report.json` | `chc audit` / `chc analyze` | `schema/report.schema.json` | `chc.report.ReportJsonWriter` |
| `ranking.json` | `chc audit` | `schema/ranking.schema.json` | `chc.report.RankingJsonWriter` |
| `graph.jsonl` | `chc audit -o DIR ROOT` | `schema/graph.schema.json` (per line) | `chc.structure.GraphJsonWriter` |
| `methods.jsonl` | `chc audit -o DIR ROOT` | `schema/methods.schema.json` (per line) | `chc.structure.MethodEdgeWriter` |

`schema/common.schema.json` holds the shared definitions.

The schemas are strict: `additionalProperties: false`, and every field the writer always emits is
required. An added, removed or renamed field therefore fails the check. The schemas were written
from the Java writers, not inferred from sample output.

`npm run contract:check` (panel) validates the fixtures in contract/fixtures against the schemas.

**Conventions the panel must handle:**
- **`num`**: a double written with Jackson `put(double)`. NaN and ±Infinity arrive as the *strings*
  `"NaN"`, `"Infinity"` and `"-Infinity"`. Real case: `report.json` `lift`/`pValue` are `"NaN"` on
  48 of HikariCP's 323 pairs.
- **`numOrNull`** (`audit.json`, `ranking.json`): an undefined value is `null`.
- **`report.json` omits optional keys instead of writing null.** This applies to `edgeBirthSha`,
  `confClientToServer`, `confServerToClient`, `reactionLag`, and the rate keys in each window.
- `report.json` is one JSON object, not NDJSON. `graph.jsonl` and `methods.jsonl` are JSONL.
- `chc audit -o DIR` writes `graph.jsonl` and `methods.jsonl` next to the other outputs.
  `methods.jsonl` gives the method-level edges (caller callable -> callee callable) under each
  class pair, sorted by (client, server, caller, callee), so a UI can drill from a pair down to
  methods.

**Tooling** (in `panel/`):
- `npm run contract:check [DIR …]` validates outputs against the schemas. With no argument it
  checks `fixtures/*`.
- `npm run contract:types` regenerates `panel/src/types/contract.gen.ts` from the schemas. Never
  edit that file by hand.

**Rules:**
1. Change a writer's output → change its schema in the same commit, regenerate the types, and
   regenerate the fixture.
2. The panel imports its data types only from `contract.gen.ts`.
3. The fixture is real output, not hand-made. The one exception is `report.json`'s `repoPath`,
   which is replaced by `HikariCP` so that no local path is committed. To regenerate it:
   ```
   git clone https://github.com/brettwooldridge/HikariCP.git H && git -C H checkout a4d93f4f85517f90e632b795486d7102e933d7ff
   bin/chc audit -o contract/fixtures/hikaricp H
   ```
   `chc audit` writes `graph.jsonl` and `methods.jsonl` itself; no separate `chc graph` run is needed.
   Then scrub `repoPath` and run `npm run contract:check`.

**Fixture gap:** there is no real `REFUSED` ranking. None of the 12 corpus systems refuses. The
schema covers the state; a fixture for it will come from a system that does refuse.

## 2. Screen inventory

Each screen lists exactly the fields it reads. "Derived" means computed in the panel from contract
fields only, with the rule stated. Anything else on a screen is out of contract.

| # | Screen | Reads | Derived |
|---|---|---|---|
| S1 | **Overview** | `audit.couplingFactor`; `audit.calibrationCard.{status,label}`; `report.history.{inputCount,survivingTransactions,dropCounts}`; `ranking.status`; top 10 of `ranking.rows` | counts of `classMetrics`, `hotspots` by `type`, `patterns` by `type` |
| S2 | **Risk ranking** (pairs, `/ranking`) | `ranking.{status,usedMetrics,clientLevelMetrics,rankLabels}`; `ranking.rows[].{client,server,score,pooledRank,withinClientRank,clientPairs,metrics}` | none. If `status = REFUSED`: no ranks; show `calibrationCard.rule` and each candidate's `reason` |
| S3 | **Pair detail** | the `ranking.rows` row; `report.pairs[]` with the same (client, server): `support`, `conf*`, `p0`, `expectedFp`, `lift`, `pValue`, `reactionLag`, `windows`, `headlineWindow`, `edgeBirthSha`; the `graph.jsonl` line: `dependencyKinds`, `relationshipKind`, `ca`, `cm`, `mm`, `icp`, `ihIcp`, `nihIcp`, `mpc`, `dac`, `dacPrime`, `instabilityFactor`, the Briand rollup; `audit.coccPairs[].cocc` | join on (client, server) |
| S4 | **Class metrics** | `audit.classMetrics[]`, all columns | none |
| S5 | **Class detail** | its `classMetrics` row; `graph.jsonl` lines where it is client (out) or server (in); `audit.idc[]` and `audit.sgc[]` where `clientFqn` = the class; `audit.volatility[]` where `fqn` = the class; `hotspots[]` whose `members` include it; `patterns[]` whose `roles` include it | filters by FQN |
| S6 | **Packages** | `classMetrics[].classFqn`; `hotspots[type = PACKAGE_CYCLE]` | package = FQN up to the last `.`; per-package count and mean of `classMetrics` columns |
| S7 | **Hotspots** (`/hotspots`) | `audit.hotspots[].{type,members}`; top-level `audit.hotspotDigest[].{entity,flags,findingCount,coChangeSupport,structuralDependents}` (absent in older audits, read as empty) | digest shown in the order the CLI wrote it (ranked); hotspots grouped by `type` |
| S8 | **Patterns** | `audit.patterns[].{type,roles}`; `audit.patternEffect[]` | none. A banner is required: detector precision is not yet measured |
| S9 | **Evidence** (scorecard + calibration) | `audit.scorecard[]`, `audit.scorecardHoldout[]`, `audit.holdout`, `audit.calibrationCard`, `audit.idcPrior` | none |
| S10 | **Client coupling profile** | `audit.idc[]`, `audit.sgc[]` | join on `clientFqn` |
| S11 | **Co-change heatmap** | `audit.coccPairs[]` | none |
| S12 | **Relationship graph** (`/graph`) | `graph.jsonl[].{client,server,uses,icp,ca,cm}`; `methods.jsonl[].{client,server,caller,callee}` (optional); `audit.hotspotDigest[].{entity,flags}`; `audit.classMetrics[].classFqn` | package of an FQN: its last segment is stripped, except that a nested class (`pkg.Outer.Inner`) resolves to the package of its outermost known class, where "known" means a graph endpoint or a `classMetrics` FQN. A node is flagged when a digest entity falls in it. Packages are joined by counting `uses` edges between them. Method call sites are read per (client, server) pair |

**Not in the contract. These screens must not be designed or built until a CLI output backs them:**
- method-level metrics per method (complexity, length, fan-in/out). There is no output;
- "methods likely to cause problems" or any per-method prediction. This is unvalidated;
- trends over time or comparison of two runs. Each output is a single snapshot;
- `chc explain` data. This is research output, not a product surface;
- editing, annotations, users or accounts. The panel is read-only over files.

**Panel vs this inventory** (checked against `panel/src/App.tsx` and `panel/src/lib/parseReport.ts`):
- Every screen S1–S12 has a route: S1 `/`, S2 `/ranking`, S3 `/packages/:pkg/classes/:cls/pairs/:server`,
  S4 `/class-metrics`, S5 `/packages/:pkg/classes/:cls`, S6 `/packages`, S7 `/hotspots`, S8 `/patterns`,
  S9 `/scorecard`, S10 `/clients`, S11 `/cocc`, S12 `/graph`.
- The upload form takes `audit.json`, `report.json` (one JSON object, not NDJSON) and `graph.jsonl`
  as required, and `ranking.json` and `methods.jsonl` as optional. `chc serve` serves the same files.
- The pattern screens read `patterns[].{type,roles}` and `patternEffect[].pattern`. There is no
  `severity` field.
