import { useEffect, useState, type CSSProperties, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { useRun, useRunLink } from "../context/RunContext.js";
import { classOf, packageOf } from "../lib/aggregations.js";
import {
  FLAG_LABEL,
  SCORE_HIGHLIGHT,
  SEVERITY_LABEL,
  buildPackageMatrix,
  deltaVsPrevious,
  highlightFromBin,
  pairPath,
  runSeries,
  scoreBins,
  scoreSplit,
  severityCounts,
  severityOf,
  type PackageMatrix,
  type RunPoint,
  type Severity,
} from "../lib/overviewModel.js";
import { toNum } from "../lib/parseReport.js";
import { loadRunSummary, type Job } from "../services/api.js";
import type { Bundle } from "../types/bundle.js";
import "./overview.css";

interface OverviewProps {
  bundle: Bundle;
}

const EMPTY_FACTORS: ReadonlyMap<string, number> = new Map();
const SEVERITIES: Severity[] = ["high", "med", "low"];

interface SiblingFactors {
  /** False while the runs' summaries are still loading. */
  settled: boolean;
  /** Run id to coupling factor, for the runs that loaded. A run that failed is absent. */
  factors: ReadonlyMap<string, number>;
}

/**
 * Loads each sibling run's coupling factor through the cached summary API. A run whose summary fails is
 * left out, so one bad run never breaks the page. `runs` is replaced only when the run list changes.
 */
function useSiblingFactors(runs: Job[]): SiblingFactors {
  const [loaded, setLoaded] = useState<{ runs: Job[]; factors: Map<string, number> } | null>(null);

  useEffect(() => {
    if (runs.length === 0) return;
    let alive = true;
    Promise.allSettled(runs.map((r) => loadRunSummary(r.id).then((s) => [r.id, s.couplingFactor] as const))).then(
      (results) => {
        if (!alive) return;
        const factors = new Map<string, number>();
        for (const result of results) {
          if (result.status === "fulfilled") factors.set(result.value[0], result.value[1]);
        }
        setLoaded({ runs, factors });
      },
    );
    return () => {
      alive = false;
    };
  }, [runs]);

  if (runs.length === 0) return { settled: true, factors: EMPTY_FACTORS };
  if (loaded === null || loaded.runs !== runs) return { settled: false, factors: EMPTY_FACTORS };
  return { settled: true, factors: loaded.factors };
}

function Kpi({ label, value, children }: { label: string; value: ReactNode; children?: ReactNode }) {
  return (
    <div className="ov-kpi">
      <div className="ov-kpi-l">{label}</div>
      <div className="ov-kpi-v">{value}</div>
      {children !== undefined && <div className="ov-kpi-s">{children}</div>}
    </div>
  );
}

/** Sparkline of run factors, oldest first. The values are also in the label for screen readers. */
function Sparkline({ values }: { values: number[] }) {
  const w = 76;
  const h = 24;
  const min = Math.min(...values);
  const range = Math.max(...values) - min || 1;
  const pts = values.map((v, i) => [2 + (i * (w - 4)) / (values.length - 1), h - 3 - ((v - min) / range) * (h - 6)] as const);
  const last = pts[pts.length - 1]!;
  return (
    <svg
      className="ov-spark"
      width={w}
      height={h}
      viewBox={`0 0 ${w} ${h}`}
      role="img"
      aria-label={`Coupling factor over ${values.length} runs: ${values.map((v) => v.toFixed(2)).join(", ")}`}
    >
      <polyline className="ln" points={pts.map((p) => p.join(",")).join(" ")} />
      <circle className="dot" cx={last[0]} cy={last[1]} r={2.4} />
    </svg>
  );
}

/** Change against the previous run. A negative change is lower coupling, which is better, so it is "good". */
function DeltaText({ delta, previousLabel }: { delta: number; previousLabel: string }) {
  const rounded = Math.round(delta * 100) / 100;
  const sign = rounded < 0 ? "−" : rounded > 0 ? "+" : "±";
  return (
    <span>
      <span className={rounded <= 0 ? "good" : "bad"} title="Lower coupling is better">
        {sign}
        {Math.abs(rounded).toFixed(2)}
      </span>{" "}
      vs {previousLabel}
    </span>
  );
}

function FactorLine({ points }: { points: RunPoint[] }) {
  const w = 520;
  const h = 190;
  const padL = 48;
  const padR = 22;
  const padT = 20;
  const padB = 30;
  const values = points.map((p) => p.factor);
  const lo = Math.min(...values);
  const hi = Math.max(...values);
  const margin = Math.max((hi - lo) * 0.2, 0.01);
  const yMin = lo - margin;
  const yMax = hi + margin;
  const x = (i: number) => padL + (i * (w - padL - padR)) / (points.length - 1);
  const y = (f: number) => padT + ((yMax - f) / (yMax - yMin)) * (h - padT - padB);
  const ticks = [yMin, (yMin + yMax) / 2, yMax];
  const last = points.length - 1;
  return (
    <svg
      className="ov-line"
      viewBox={`0 0 ${w} ${h}`}
      width="100%"
      role="img"
      aria-label={`Coupling factor by run: ${points.map((p) => `${p.label} ${p.factor.toFixed(2)}`).join(", ")}`}
    >
      {ticks.map((t) => (
        <g key={t}>
          <line className="ov-grid" x1={padL} x2={w - padR} y1={y(t)} y2={y(t)} />
          <text className="ov-axis" x={padL - 8} y={y(t) + 4} textAnchor="end">
            {t.toFixed(2)}
          </text>
        </g>
      ))}
      <polyline className="ov-ln" fill="none" points={points.map((p, i) => `${x(i)},${y(p.factor)}`).join(" ")} />
      {points.map((p, i) => (
        <g key={p.id}>
          <circle className="ov-dot" cx={x(i)} cy={y(p.factor)} r={3.5} />
          <text className="ov-axis" x={x(i)} y={h - 8} textAnchor="middle">
            {p.label}
          </text>
        </g>
      ))}
      <text className="ov-value" x={x(last)} y={y(points[last]!.factor) - 10} textAnchor="middle">
        {points[last]!.factor.toFixed(2)}
      </text>
    </svg>
  );
}

function ScoreHistogram({ bins, highlight }: { bins: number[]; highlight: boolean }) {
  const w = 520;
  const h = 190;
  const padL = 48;
  const padB = 28;
  const padT = 14;
  const slot = (w - padL - 22) / bins.length;
  const barW = slot - 6;
  const max = Math.max(1, ...bins);
  const from = highlightFromBin(bins.length);
  return (
    <svg
      className="ov-hist"
      viewBox={`0 0 ${w} ${h}`}
      width="100%"
      role="img"
      aria-label={`Distribution of pair scores: ${bins.map((c, i) => `${(i / bins.length).toFixed(1)} to ${((i + 1) / bins.length).toFixed(1)}: ${c}`).join("; ")}`}
    >
      {bins.map((count, i) => {
        const barH = (count / max) * (h - padT - padB);
        const bx = padL + i * slot;
        const hot = highlight && i >= from;
        return (
          <g key={i}>
            {count > 0 && (
              <rect className={hot ? "ov-bar hot" : "ov-bar"} x={bx} y={h - padB - barH} width={barW} height={barH} rx={2} />
            )}
            {count > 0 && (
              <text className="ov-axis" x={bx + barW / 2} y={h - padB - barH - 4} textAnchor="middle">
                {count}
              </text>
            )}
            <text className="ov-axis" x={bx + barW / 2} y={h - 10} textAnchor="middle">
              {(i / bins.length).toFixed(1)}
            </text>
          </g>
        );
      })}
      <line className="ov-base" x1={padL} x2={w - 22} y1={h - padB} y2={h - padB} />
      <text className="ov-axis" x={padL - 8} y={h - padB} textAnchor="end">
        0
      </text>
      <text className="ov-axis" x={padL - 8} y={padT + 4} textAnchor="end">
        {max}
      </text>
    </svg>
  );
}

function heatStyle(count: number, max: number): CSSProperties {
  const ratio = max > 0 ? count / max : 0;
  return {
    background: `color-mix(in srgb, var(--heat) ${Math.round(ratio * 100)}%, var(--surface))`,
    color: ratio >= 0.8 ? "var(--accent-ink)" : "var(--ink)",
  };
}

function PackageMatrixTable({ matrix, linkTo }: { matrix: PackageMatrix; linkTo: string }) {
  const { packages, counts, max } = matrix;
  return (
    <table className="ov-dsm" aria-label="Package coupling matrix">
      <caption className="sr-only">Class pairs between top-level packages. Each row package depends on the column package.</caption>
      <thead>
        <tr>
          <th scope="col">
            <span className="sr-only">Depends on</span>
          </th>
          {packages.map((p) => (
            <th key={p} scope="col" className="top">
              <span>{p}</span>
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {packages.map((row, i) => (
          <tr key={row}>
            <th scope="row">{row}</th>
            {packages.map((col, j) => {
              if (i === j) {
                return (
                  <td key={col} className="ov-diag">
                    <span className="sr-only">{row} within itself, not counted</span>
                  </td>
                );
              }
              const n = counts[i]![j]!;
              return (
                <td key={col} style={heatStyle(n, max)}>
                  {n > 0 ? (
                    <Link to={linkTo} aria-label={`${row} depends on ${col}: ${n} class pairs`}>
                      {n}
                    </Link>
                  ) : (
                    <span className="muted">0</span>
                  )}
                </td>
              );
            })}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/**
 * Overview: the run's headline numbers, the package coupling matrix, the top hotspots, the top ranked pairs,
 * the coupling factor across sibling runs, and the pair score distribution. Sections that need data the
 * run does not have are left out, or show one sentence saying why.
 */
export function Overview({ bundle }: OverviewProps) {
  const { audit, report, graph, ranking } = bundle;
  const { job, runs } = useRun();
  const link = useRunLink();
  const siblings = useSiblingFactors(runs);

  const factor = toNum(audit.couplingFactor);
  const series = runSeries(runs, siblings.factors);
  const delta = deltaVsPrevious(runs, job?.id ?? null, siblings.factors, factor);
  const digest = audit.hotspotDigest;
  const severities = severityCounts(digest);
  const packageCount = new Set(audit.classMetrics.map((c) => packageOf(c.classFqn))).size;
  const card = audit.calibrationCard;
  const matrix = buildPackageMatrix(graph, 10, audit.classMetrics.map((m) => m.classFqn));
  const rankingShown = ranking !== null && ranking.status !== "REFUSED";
  const rankingRows = ranking?.rows ?? [];
  const topPairs = [...rankingRows].sort((a, b) => a.pooledRank - b.pooledRank).slice(0, 5);
  const scores = rankingRows.flatMap((r) => (r.score === null ? [] : [r.score]));
  const split = scoreSplit(scores);

  const sparkPending = runs.length > 0 && !siblings.settled;

  return (
    <div className="ov">
      <div className="pagehead">
        <div>
          <h1>Overview</h1>
          <p>Where classes in this repository change together, and what is worth fixing first.</p>
        </div>
      </div>

      <section className="panel ov-kpis" aria-label="Summary">
        <Kpi
          label="Coupling factor"
          value={factor.toFixed(2)}
        >
          {series.length >= 2 && <Sparkline values={series.map((p) => p.factor)} />}
          {sparkPending && <span className="muted">—</span>}
          {delta !== null && <DeltaText delta={delta.delta} previousLabel={delta.previousLabel} />}
        </Kpi>
        <Kpi label="Input commits" value={report.history.inputCount.toLocaleString("en-US")}>
          <span>{report.history.survivingTransactions.toLocaleString("en-US")} survive filtering</span>
        </Kpi>
        <Kpi label="Classes analyzed" value={audit.classMetrics.length.toLocaleString("en-US")}>
          <span>{packageCount === 1 ? "1 package" : `${packageCount} packages`}</span>
        </Kpi>
        <Kpi label="Hotspots" value={digest.length.toLocaleString("en-US")}>
          {digest.length === 0 && <span className="muted">None found</span>}
          {SEVERITIES.filter((s) => severities[s] > 0).map((s) => (
            <span key={s} className={`tag ${s}`} title="Severity from the number of distinct flags: 1 Low, 2 Medium, 3 or more High">
              {severities[s]} {SEVERITY_LABEL[s].toLowerCase()}
            </span>
          ))}
        </Kpi>
        <Kpi label="Calibration" value={card.status}>
          <span>{card.label}</span>
        </Kpi>
      </section>

      <div className="ov-main">
        <section className="panel" aria-labelledby="ov-matrix-title">
          <header>
            <div>
              <h3 id="ov-matrix-title">Package coupling</h3>
              <p>
                Row package depends on column package. Darker means more class pairs.
                {matrix.total > matrix.packages.length && ` Showing the ${matrix.packages.length} busiest of ${matrix.total} packages.`}
              </p>
            </div>
            {matrix.max > 0 && (
              <div className="ov-legend">
                0<span className="ov-ramp" aria-hidden="true" />
                {matrix.max}
              </div>
            )}
          </header>
          <div className="pad scroll">
            {matrix.packages.length === 0 ? (
              <p className="muted">No class pairs cross package boundaries in this run.</p>
            ) : (
              <PackageMatrixTable matrix={matrix} linkTo={link("/ranking")} />
            )}
          </div>
        </section>

        <section className="panel" aria-labelledby="ov-attn-title">
          <header>
            <div>
              <h3 id="ov-attn-title">Needs attention</h3>
              <p>Severity counts distinct flags: 1 Low, 2 Medium, 3 or more High.</p>
            </div>
            {digest.length > 0 && (
              <Link className="link" to={link("/hotspots")}>
                All {digest.length} hotspots
              </Link>
            )}
          </header>
          {digest.length === 0 ? (
            <p className="pad muted">No hotspots in this run.</p>
          ) : (
            <ul className="ov-attn">
              {digest.slice(0, 5).map((entry) => {
                const sev = severityOf(entry);
                const flags = [...new Set(entry.flags)];
                return (
                  <li key={entry.entity}>
                    <span className={`tag ${sev}`} title={`${flags.length} distinct flag${flags.length === 1 ? "" : "s"}`}>
                      {SEVERITY_LABEL[sev]}
                    </span>
                    <div className="ov-tt">
                      <b>{classOf(entry.entity)}</b>
                      <span className="mono xs muted">{packageOf(entry.entity)}</span>
                      <span className="xs">{flags.map((f) => FLAG_LABEL[f]).join(", ")}</span>
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </section>
      </div>

      {ranking !== null && (
        <section className="panel" aria-labelledby="ov-pairs-title">
          <header>
            <div>
              <h3 id="ov-pairs-title">Most coupled pairs</h3>
              <p>Client class, server class, and score from the calibrated ranking.</p>
            </div>
            {rankingShown && (
              <Link className="link" to={link("/ranking")}>
                All {rankingRows.length} pairs
              </Link>
            )}
          </header>
          {!rankingShown ? (
            <p className="pad">{card.rule}</p>
          ) : topPairs.length === 0 ? (
            <p className="pad muted">The ranking has no pairs.</p>
          ) : (
            <div className="scroll">
              <table className="tbl">
                <thead>
                  <tr>
                    <th scope="col">Client</th>
                    <th scope="col">Server</th>
                    <th scope="col" className="num">
                      Score
                    </th>
                    <th scope="col" className="ov-barcol">
                      <span className="sr-only">Score bar</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {topPairs.map((r) => {
                    const href = link(pairPath(r.client, r.server));
                    const pct = r.score === null ? 0 : Math.min(1, Math.max(0, r.score)) * 100;
                    return (
                      <tr key={`${r.client}\t${r.server}`}>
                        <td>
                          <Link to={href} title={r.client}>
                            {classOf(r.client)}
                          </Link>
                          <div className="xs muted">{packageOf(r.client)}</div>
                        </td>
                        <td>
                          <Link to={href} title={r.server}>
                            {classOf(r.server)}
                          </Link>
                          <div className="xs muted">{packageOf(r.server)}</div>
                        </td>
                        <td className="num">{r.score === null ? "—" : r.score.toFixed(3)}</td>
                        <td>
                          {r.score !== null && (
                            <span className="ov-track" aria-hidden="true">
                              <i style={{ width: `${pct}%` }} />
                            </span>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </section>
      )}

      {(series.length >= 2 || rankingShown) && (
        <div className="ov-two">
          {series.length >= 2 && (
            <section className="panel" aria-labelledby="ov-run-title">
              <header>
                <div>
                  <h3 id="ov-run-title">Coupling factor by run</h3>
                  <p>Lower is better.</p>
                </div>
              </header>
              <div className="pad">
                <FactorLine points={series} />
              </div>
            </section>
          )}
          {rankingShown && (
            <section className="panel" aria-labelledby="ov-dist-title">
              <header>
                <div>
                  <h3 id="ov-dist-title">Score distribution</h3>
                  <p>
                    {split.scored} scored pairs.{" "}
                    {split.highlight
                      ? `${split.atOrAbove} at ${SCORE_HIGHLIGHT} or above, highlighted.`
                      : `${split.atOrAbove} at ${SCORE_HIGHLIGHT} or above.`}
                  </p>
                </div>
              </header>
              <div className="pad">
                {scores.length === 0 ? (
                  <p className="muted">No pair has a score.</p>
                ) : (
                  <ScoreHistogram bins={scoreBins(scores)} highlight={split.highlight} />
                )}
              </div>
            </section>
          )}
        </div>
      )}
    </div>
  );
}
