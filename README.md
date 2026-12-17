# coupling-history-checker (`chc`)

`chc` is a command-line tool for Java projects. It mines a project's git history
to answer one question for every ordered `(client, server)` class pair: when
`server` changed, was that change hidden from `client` (absorbed) or exposed to
it (`client` had to change too)?

It combines three sources of evidence:

- **Static structural coupling** from JavaParser with SymbolSolver. No build is required.
- **Historical co-change** from JGit.
- **Atomic change decomposition** in the style of Chianti, which classifies each
  commit's edits into kinds such as add, delete, change-method and change-class.

For each pair it reports the structural metrics (CBO, out-degree), the
co-change evidence, and **IDC** (impact dependency coupling): the sum over a
client's outgoing dependencies of the target's probability of an
interface-visible change. The tool then scores every pair and checks which
structural and class metrics predict the historical outcome.

The target repository is opened read-only (`git show <sha>:<path>`, no checkout,
no working-tree writes).

## Screenshots

The web panel (`panel/`, see below) on a `chc audit` of HikariCP. The graph view shows the
package-level coupling; red marks cycles and hotspot classes:

![Graph view of the web panel on HikariCP](docs/images/panel-graph.png)

The metrics view lists the per-class measures, such as CBO, RFC, LCOM, WMC, afferent (Ca) and
efferent (Ce) coupling, and instability:

![Metrics view of the web panel on HikariCP](docs/images/panel-metrics.png)

## Install

Each release on GitHub has the self-contained jar (`chc-<version>.jar`, needs Java 21):

```bash
java -jar chc-0.1.2.jar --help
```

The same release is published as a container image:

```bash
docker run --rm ghcr.io/ehsanmo/chc:0.1.2 --help
```

## Build

Requires JDK 21 and Maven.

```bash
mvn package
```

This produces `target/chc.jar`, a self-contained fat jar. Run the tool through
the wrapper:

```bash
bin/chc <command> [options]
```

`bin/chc` refuses to run if `target/chc.jar` is older than `src/main`, so a stale
build cannot silently audit old code. The default JVM options are
`-Xmx8g -Xss32m`. Override them with `JAVA_OPTS`.

## Commands

| Command | What it does |
|---|---|
| `chc classes <src-dir>` | Count Java type declarations under a directory. |
| `chc graph <src-dir>` | Emit the structural coupling graph for a Java repo as JSONL. |
| `chc history <repo>` | Extract commit history and report filter-stack drop counts as JSON. |
| `chc changes <repo> <sha>` | Decompose one commit into Chianti atomic changes (AC/DC/AM/DM/CM/LC/...). |
| `chc analyze <repo> [-o dir]` | Score every (client, server) pair and write a JSON and an HTML report. |
| `chc validate <repo> [-o dir]` | Check the propagation score against a SLOC baseline, calibration constants, and Δ-window sensitivity. |
| `chc audit <repo> [-o dir]` | Run every analysis (pair scores, class metrics, hotspots, pattern annotations, IDC, SGC profiles, predictor scorecard) and write a combined report. |
| `chc advise <audit-dir> [-o dir]` | Turn an audit output directory into ranked refactoring advice (advice.json, advice.md). Reads audit.json and graph.jsonl; runs no analysis. |
| `chc explain <repo> <client> <server>` | Dump one (client, server) edge commit by commit, for checking the co-change proxy by hand. |
| `chc exit-test <repo>` | Calibrate the ranking on a 3-way temporal split, then report precision@20 on the last window against simple baselines. |
| `chc idc-release ...` | Release-level IDC and out-degree per client class from release tags (uses the Python miner, see below). |
| `chc vhat-check ...` | Check how well the volatility estimate predicts interface changes in hold-out transitions (uses the Python script). |
| `chc design-check ...` | Check whether a pattern lowers impact coupling, without using history. |
| `chc shield-snapshots <repo>` | Pick the yearly snapshots of one repo, run the pattern detector on each, and write the snapshot, chain and rename tables. |
| `chc replay <repo> -o <dir>` | Replay historical Java API edits against their parent snapshots. |
| `chc serve` | Run a local HTTP intake API (127.0.0.1 only, token required): submit a source, run the audit, fetch the results. |

Run `bin/chc <command> --help` for the options of each command.

### Research commands

`vhat-check`, `shield-snapshots`, `exit-test` and `explain` were written for the accompanying study. They
are kept so the study can be reproduced, and they expect that study's inputs (for example the
`results/` layout of `vhat-check`). They are not general-purpose analyses. `chc audit` is
the full entry point for a real repository. It walks the history twice
internally (once for the pair report, once inside the scorecard's validation
pass), so expect it to be slow on large repositories.

Output files are written to the directory given with `-o`, or to a default
directory named after the command (`chc-audit/`, `chc-report/`, `chc-validate/`).

### chc advise

`chc advise <audit-dir>` reads the `audit.json` and `graph.jsonl` that `chc audit -o` wrote
and ranks refactoring cards by priority. It writes `advice.json` (the card data) and `advice.md`
(the top 15 cards, readable) into the same directory, or into `-o`. `chc audit` and `chc serve`
produce these files too (`chc serve` writes them next to the audit output).

Each card has one or more diagnosis codes:

- `GOD_CLASS`: low cohesion, many methods and a large API (extract a class).
- `WIDE_API`: a large public surface relative to what clients use (interface segregation).
- `UNSTABLE_HUB`: a volatile class that many others depend on (a stable interface in front).
- `UNSHIELDED_CLIENT`: a client that depends on many classes without a shield (put one in front).
- `HIDDEN_COUPLING`: co-changing classes with no explicit dependency (make it explicit or merge).
- `PACKAGE_CYCLE`: packages that depend on each other in a cycle.

The web panel shows the cards under **Advice**. Accessor-only (data) classes get no `GOD_CLASS`
or `WIDE_API`. Test and mock code, and entities that are not in the audit's class metrics (deleted
classes), get no card; a package flagged `PACKAGE_CYCLE` gets a `package` card (`kind`).

## Docker

The published image is `ghcr.io/ehsanmo/chc` (see Install). The `Dockerfile` builds a multi-stage image on JDK 21:

```bash
docker build -t chc .
docker run --rm chc --help
docker run --rm -v /path/to/repo:/data -v "$PWD/out:/out" chc audit /data -o /out
```

Without `-o /out` the reports are written inside the container and lost when it exits.

Mount a clean clone, not a working copy you use daily. A running git fsmonitor leaves a
socket (`.git/fsmonitor--daemon.ipc`) in the repository, and a socket cannot be read through
a bind mount, so `chc audit` in the container fails on `/data/.git`. Either run
`git config core.fsmonitor false` and `git fsmonitor--daemon stop` in the repository, or
mount a fresh clone.

The image runs as the non-root user with UID 10001. On Linux, make the host output directory
writable by that UID, or run the container with `--user "$(id -u):$(id -g)"`.

The image's default heap settings are in `JAVA_OPTS`. Override them for larger
or smaller repositories:

```bash
docker run --rm -v /path/to/repo:/data -v "$PWD/out:/out" -e JAVA_OPTS="-Xmx12g -Xss32m" chc audit /data -o /out
```

The image contains the `python/` mining scripts but no Python interpreter, so
`idc-release` and `vhat-check` do not run in it. Use an image that has Python 3.10 or
newer with the packages in `python/requirements-mining.txt` for those two commands.

`quickstart.sh` builds the image, clones HikariCP (pinned to a fixed commit),
runs `chc audit` on it, and prints the wall time of each step. Each run creates a
fresh `chc-quickstart.XXXXXX` directory under `${TMPDIR:-/tmp}` (or under
`CHC_QUICKSTART_DIR`) and writes the reports to its `out/` subdirectory. The script
never deletes existing directories. The clone and output are kept in that directory
(the script prints its absolute path); delete it yourself when you are done. Set
`CHC_QUICKSTART_URL` or `CHC_QUICKSTART_REF` to change the repository or the commit.

## Python mining scripts

Two subcommands call Python scripts in `python/`:

- `chc idc-release` runs `python/idc_release.py`, which reuses the bundled reference
  mining driver in `python/reference/`. Pass `--study-config NAME` (spark, kafka, cassandra,
  netty or hadoop) to apply that study system's configuration; without it a generic
  configuration is used.
- `chc vhat-check RESULTS_DIR` runs `python/vhat_holdout_check.py` on the results of that
  driver. The results folder is a required argument.

Set up the Python environment once:

```bash
pip install -r python/requirements-mining.txt
```

The scripts need Python 3.10 or newer, with tree-sitter for the Java parser.
`chc` finds them through `$CHC_IDC_SCRIPT` and `$CHC_VHAT_SCRIPT`, or through
the `python/` directory of the install (the repository root when running from
`target/`). The current working directory is never searched.

## Web panel

`panel/` is a React and Vite front end for the results. It can load a report
file, or run the analysis itself through the local `chc serve` API.

```bash
cd panel
npm install
npm run dev
```

To run analyses from the panel, start the API from the repository root first
with `bin/chc serve`. It listens on `127.0.0.1:8787` and prints an access token to
stderr once at startup. Every `/api` request must send that token in the
`X-Chc-Token` header. Start the panel with the same token:

```bash
CHC_SERVE_TOKEN=<token printed by chc serve> npm run dev
```

The Vite proxy adds the header, so the token stays on the server side and is not sent
to the browser. To choose the token yourself, pass `--token` to `chc serve` (at least
16 characters) or set `CHC_SERVE_TOKEN` before starting it.

`chc serve` is meant for a single-user machine. The token stops other local users and
processes from starting analyses, but it is not a multi-user access control. Do not
expose the port to a network.

Git sources must be `https` URLs without credentials. The server clones them into
`<data-dir>/sources/` (default `~/.chc/sources/`) and removes symbolic links from the
checkout. A clone is replaced the next time its URL is analysed. Clones are not removed
with their jobs, so delete that directory by hand when you no longer need it.

## Tests

```bash
mvn test
```

## License

Apache License 2.0. See [LICENSE](LICENSE).

`src/test/resources/pattern-benchmark` contains third-party code under its own licences
(see `src/test/resources/pattern-benchmark/THIRD-PARTY.md`). Those fixtures are not covered
by the Apache-2.0 licence of this repository.
