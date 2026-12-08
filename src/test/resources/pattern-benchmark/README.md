# ADAPTER / BRIDGE labelled benchmark

```
 case dir (trimmed upstream sources at their upstream paths + case.json)
        │
        ▼
 PatternDetector.detect(case dir) ──► instances
        │
        ▼
 expect[] all found?  forbid[] none found?  ──► matches / does not match
        │
        ▼
 status: expected → PASS|FAIL (FAIL breaks the build)   xfail → XFAIL|XPASS|FAIL
         out-of-scope → OOS-MATCH|OOS-MISS              observe → REPORTED|NOT-REPORTED
        │
        ▼
 per label: cases, how many match their expectation
```

Real open-source classes labelled against two Wikipedia pages only:
[Adapter pattern](https://en.wikipedia.org/w/index.php?title=Adapter_pattern&oldid=1340717395)
(revision 1340717395, 2026-02-27) and
[Bridge pattern](https://en.wikipedia.org/w/index.php?title=Bridge_pattern&oldid=1352638337)
(revision 1352638337, 2026-05-05). Each case is self-contained: no corpus clone is needed.

**Run:** `scripts/pattern-benchmark/run.sh` (prints every case, then the per-label table), or
`mvn -o test -Dtest=PatternBenchmarkTest` (one dynamic test per case).

## Labels

| label | meaning |
|---|---|
| `confirmed-positive` | a real instance of the rule; `expect` holds its roles |
| `confirmed-negative` | not an instance; `forbid` holds the instance that must not be reported |
| `ambiguous` | the pages do not settle it; `expect` holds the positive reading, reported only (status `observe`) |
| `false-positive-regression` | a not-an-instance case some detector version reported |
| `false-negative-regression` | a real instance some detector version missed |

## Status

| status | build | runner |
|---|---|---|
| `expected` | must match | PASS / FAIL |
| `xfail` | unflagged expectations must hold; a flagged one must still fail (XPASS fails the build: drop the flags, set `expected`) | XFAIL / XPASS / FAIL |
| `out-of-scope` | skipped (a later item, e.g. JDK Targets) | OOS-MATCH / OOS-MISS |
| `observe` | skipped (`ambiguous` only) | REPORTED / NOT-REPORTED |

## `case.json`

| field | |
|---|---|
| `id` | the directory name |
| `rule` | `ADAPTER` or `BRIDGE`: the rule the case is about |
| `label`, `status`, `statusNote` | above; a note is required unless `expected` |
| `source` | `repository`, `revision` (commit SHA or Wikipedia oldid), `tag`, `files` (upstream paths), `license`, `trimming` |
| `expect` / `forbid` | `{type, roles: {ROLE: [fqn, ...]}, xfail?}`: a subset match on one detected instance of that type; `roles` must be non-empty; `xfail` (the reason) only in `xfail` cases |
| `futureExpect`, `futureNote` | documentation only, never asserted |
| `justification` | one line against the Wikipedia page |

Unknown keys are rejected. A positive, false-negative or ambiguous case needs an `expect` of its
`rule`'s type; a negative or false-positive case needs a `forbid` of it. Every fixture file must
parse as Java 21, so a forbid cannot pass on an unparsed file.

## Cases (current detector)

| case | rule | label | status | verdict on main |
|---|---|---|---|---|
| adapter-wikipedia-phone | ADAPTER | confirmed-positive | expected | PASS |
| adapter-wikipedia-runtime-provider | ADAPTER | confirmed-positive | expected | PASS |
| adapter-slf4j-jdk14-logger | ADAPTER | confirmed-positive | expected | PASS |
| adapter-cc-iterator-enumeration | ADAPTER | confirmed-positive | out-of-scope | OOS-MISS |
| adapter-cc-enumeration-iterator | ADAPTER | confirmed-positive | out-of-scope | OOS-MISS |
| adapter-cc-transforming-comparator | ADAPTER | false-positive-regression | expected | PASS |
| adapter-jdk-stream-decoder | ADAPTER | false-negative-regression | expected | PASS |
| adapter-jdk-stream-encoder | ADAPTER | false-negative-regression | expected | PASS |
| adapter-spring-message-listener-adapter | ADAPTER | ambiguous | observe | NOT-REPORTED |
| bridge-wikipedia-account | BRIDGE | confirmed-positive | xfail | XFAIL |
| bridge-lang-strsubstitutor | BRIDGE | confirmed-negative | expected | PASS |
| bridge-guava-splitter | BRIDGE | confirmed-negative | expected | PASS |
| bridge-lang-strtokenizer | BRIDGE | ambiguous | observe | REPORTED |

Each fixture was checked against the detector's output on the full upstream project where a
corpus clone exists (commons-collections, commons-lang, guava): the instances naming the case's
classes agree (the TransformingComparator fixture keeps 3 of the 15 concrete strategies).
Against the earlier detector the TransformingComparator case reports ADAPTER and the JDK cases
report the InputStreamReader→StreamDecoder proxy as ADAPTER; both are pinned by `forbid`. The
current detector follows same-class helpers, which turns both JDK cases from XFAIL to PASS; their
xfail flags are gone. A later revision briefly failed slf4j's `forbid` (the adapter's own base class
LegacyAbstractLogger as an adaptee), and a follow-up fixed that.

## Trimming and licences

Sources are copied from the upstream revision with Javadoc removed; every other line is upstream
text unless the case's `trimming` says otherwise (StrBuilder is cut to the members StrTokenizer's
case needs, with each gap marked; the Wikipedia run-time adapter gets a package line and a ClassA
stub). Every copied file starts with a one-line comment saying it was modified (or, for the
Wikipedia listings, where it comes from), followed by its upstream licence header where upstream
has one. Licences and upstream NOTICE texts: [THIRD-PARTY.md](THIRD-PARTY.md). The files are test
data: they are never compiled, only parsed by the detector.
