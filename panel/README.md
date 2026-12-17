# CHC panel

A React 19 + TypeScript + Vite single-page app for browsing the output of a
`chc audit` run. It is a **local viewer**: you produce the data with the CLI and
load it into the page; the panel itself does not run `chc`.

## Data

`chc audit <repo> -o <out>` writes five data files (plus two HTML reports) into `<out>`. The upload
form takes six data files (`advice.json` comes from `chc advise`). The contract (`../contract/README.md`) is the reference for every field.

| File | Required | Format | Contents |
|---|---|---|---|
| `audit.json` | yes | JSON object | class metrics, hotspots, patterns, predictor scorecard, calibration card, co-change pairs |
| `report.json` | yes | JSON object (one document) | `{repoPath, history, pairs}`: pair-level scores per `(client, server)` |
| `graph.jsonl` | yes | JSON Lines, one class-pair edge per line | coupling metrics per `(client, server)` |
| `ranking.json` | no | JSON object | pair ranking (`status`, `rows`); absent means no ranking page data |
| `advice.json` | no | JSON object | ranked refactoring cards (`repo`, `predictiveMetrics`, `cards`), written by `chc advise`; absent means no advice page data |
| `methods.jsonl` | no | JSON Lines | method-level edges under each class pair |

`quickstart.sh` in the repository root produces all five on HikariCP in under a minute (see the root
`README.md`).

## Run

```bash
npm install
npm run dev
```

Open the dev URL, then upload the files from the same `chc audit` output directory. `audit.json`,
`report.json` and `graph.jsonl` are required; navigation appears once they parse.

### Run with the analysis server

The panel can also run the analysis itself through `chc serve`:

1. Terminal 1, from the repository root: run the server via `bin/chc serve`. The analysis itself runs on a dedicated large-stack thread, but `bin/chc` is the supported launcher. It listens on `127.0.0.1:8787` and prints an access token to stderr once.
2. Terminal 2: `CHC_SERVE_TOKEN=<that token> npm run dev`. The Vite proxy sends the token as the `X-Chc-Token` header on every `/api` request; without it the server answers 401 and the panel asks for the token.
3. Open the dev URL and paste a local directory or an `https` git URL into the form, then click Analyze. The form shows the stage (Queued, Cloning, Analyzing, Done) and loads the result when it is done. Earlier analyses are listed below the form; use Open to load one again.

Vite proxies `/api` to the server, so the panel makes same-origin calls. Git sources must be `https` URLs with no credentials in the URL (plain `http` is refused). SSH git URLs (`ssh://`, `git@...`) are not supported. Local paths must be absolute. The file upload still works for existing `chc audit` outputs.

Trust model: the dev and preview proxies inject the access token into every forwarded request, so whoever can reach the Vite server can use the API as the panel does. Run `npm run dev` and `npm run preview` only on a single-user machine. Do not run `vite --host`, and do not expose the preview server to other users or networks; doing so would let them start analyses through `chc serve`.

Tests need Node 22.19 or later.

## Pages

| Route | Shows |
|---|---|
| `/` | Overview — summary cards, or the upload form until data is loaded |
| `/hotspots` | Ranked hotspot digest, then hotspots grouped by type |
| `/graph` | Relationship graph: packages → classes of one package → method call sites of one pair |
| `/ranking` | Pair ranking (or why ranking was refused) |
| `/advice` | Ranked refactoring suggestions per class: diagnoses, balance and key evidence, filterable by diagnosis and confidence |
| `/packages` | Packages → classes → pair drill-down |
| `/class-metrics` | CK/Martin class metrics |
| `/clients` | Per-client IDC and SGC profiles, alphabetical, not ranked |
| `/patterns` | Pattern-role annotations (informational only) |
| `/cocc` | Conceptual-coupling heatmap |
| `/scorecard` | The calibration card (which candidates rank this repo, or why it refused), then per-metric predictor verdicts and AUC |

The graph drills down in three steps: click a package node to see its classes, click an edge
between two classes to see the method call sites for that pair, and use the breadcrumb to go back.

## Scripts

| Command | Does |
|---|---|
| `npm run dev` | Vite dev server with HMR |
| `npm run build` | Type-check (`tsc -b`) then production build to `dist/` |
| `npm test` | Vitest suite (jsdom + Testing Library) |
| `npm run lint` | oxlint |
| `npm run preview` | Serve the built `dist/` |

## Status

The panel reads the CLI contract in `../contract/`. Types come from `src/types/contract.gen.ts`, which
is generated (`npm run contract:types`, never edited by hand). `npm run contract:check` validates the
CLI outputs against the schemas.
