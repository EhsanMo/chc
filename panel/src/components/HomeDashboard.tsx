import { useMemo } from "react";
import { Link } from "react-router-dom";
import { buildHome, type HomeModel, type HomeRow } from "../lib/homeModel.js";
import { formatWhen, groupRepos, TAG_CLASS } from "../lib/repos.js";
import { useSummaries } from "../lib/useSummaries.js";
import type { Job } from "../services/api.js";
import "../pages/dashboard.css";

const TRACK_HEIGHT = 28;
const MID = TRACK_HEIGHT / 2;

function axisText(value: number): string {
  return value >= 1 ? value.toFixed(0) : value.toFixed(2);
}

/** The delta text and its colour class. Lower is better, so a negative change is shown as good. */
function deltaParts(delta: number): { text: string; className: string; title: string } {
  const rounded = delta.toFixed(2);
  if (Number(rounded) === 0) return { text: "0.00", className: "muted", title: "No change from the previous analysis" };
  const down = delta < 0;
  return {
    text: down ? rounded : `+${rounded}`,
    className: down ? "good" : "bad",
    title: `${down ? "Down" : "Up"} ${Math.abs(Number(rounded)).toFixed(2)} from the previous analysis`,
  };
}

/** Accessible summary of one row, for the track's role="img" label. */
function trackLabel(row: HomeRow): string {
  const parts = [`${row.name}: coupling factor ${row.latest === null ? "unknown" : row.latest.toFixed(2)}`, `${row.points.length} ${row.points.length === 1 ? "analysis" : "analyses"}`];
  if (row.delta !== null && row.latest !== null) {
    const rounded = Math.abs(row.delta).toFixed(2);
    if (Number(rounded) === 0) parts.push("unchanged from the previous one");
    else parts.push(`${row.delta < 0 ? "down" : "up"} ${rounded} from the previous one`);
  }
  return parts.join(", ");
}

function Track({ row, axisMax }: { row: HomeRow; axisMax: number }) {
  const scale = (factor: number) => `${(factor / axisMax) * 100}%`;
  const newest = row.points.length - 1;
  return (
    <svg className="hd-track" height={TRACK_HEIGHT} role="img" aria-label={trackLabel(row)}>
      <line x1="0%" x2="100%" y1={MID} y2={MID} className="hd-base" />
      <line x1="0%" x2="0%" y1={0} y2={TRACK_HEIGHT} className="hd-guide" />
      <line x1="50%" x2="50%" y1={0} y2={TRACK_HEIGHT} className="hd-guide" />
      <line x1="100%" x2="100%" y1={0} y2={TRACK_HEIGHT} className="hd-guide" />
      {row.points.slice(1).map((point, i) => (
        <line key={`${point.runId}-link`} x1={scale(row.points[i]!.factor)} x2={scale(point.factor)} y1={MID} y2={MID} className="hd-link" />
      ))}
      {row.points.map((point, i) =>
        row.latestIsNewest && i === newest ? (
          <circle key={point.runId} cx={scale(point.factor)} cy={MID} r={5} className="hd-dot hd-dot-new">
            <title>{`${point.factor.toFixed(2)}, analysis on ${point.label}`}</title>
          </circle>
        ) : (
          <circle key={point.runId} cx={scale(point.factor)} cy={MID} r={3} className="hd-dot">
            <title>{`${point.factor.toFixed(2)}, analysis on ${point.label}`}</title>
          </circle>
        ),
      )}
    </svg>
  );
}

function FactorRow({ row, axisMax }: { row: HomeRow; axisMax: number }) {
  const delta = row.delta === null ? null : deltaParts(row.delta);
  return (
    <li className="hd-row">
      <div className="hd-name">
        {row.linkRunId !== null ? (
          <Link to={`/runs/${encodeURIComponent(row.linkRunId)}`} title={row.source}>
            {row.name}
          </Link>
        ) : (
          <span title={row.source}>{row.name}</span>
        )}
      </div>
      <Track row={row} axisMax={axisMax} />
      <div className="hd-value">
        {row.pending ? (
          <span className="muted">
            <span aria-hidden="true">…</span>
            <span className="hd-sr">Loading</span>
          </span>
        ) : row.latest === null ? (
          <span className="muted xs">Not available</span>
        ) : (
          <>
            <b className="hd-factor">{row.latest.toFixed(2)}</b>
            {delta && (
              <div className={`hd-delta xs ${delta.className}`} title={delta.title}>
                {delta.text}
              </div>
            )}
          </>
        )}
      </div>
    </li>
  );
}

function Stats({ stats }: { stats: HomeModel["stats"] }) {
  const cells = [
    { label: "Repositories", value: stats.repositories, className: "" },
    { label: "Analyses", value: stats.runs, className: "" },
    { label: "Running now", value: stats.running, className: "" },
    { label: "Last run failed", value: stats.failed, className: stats.failed > 0 ? "hd-high" : "" },
  ];
  return (
    <section className="panel hd-stats" aria-label="Summary">
      {cells.map((cell) => (
        <div className="hd-stat" key={cell.label}>
          <div className="hd-stat-l">{cell.label}</div>
          <div className={`hd-stat-v ${cell.className}`}>{cell.value}</div>
        </div>
      ))}
    </section>
  );
}

export default function HomeDashboard({ jobs }: { jobs: Job[] }) {
  const repos = useMemo(() => groupRepos(jobs), [jobs]);
  const doneIds = useMemo(() => repos.flatMap((repo) => repo.doneRuns.map((run) => run.id)), [repos]);
  const summaries = useSummaries(doneIds);
  const home = useMemo(() => buildHome(repos, summaries), [repos, summaries]);

  return (
    <div className="hd">
      <Stats stats={home.stats} />

      <div className="hd-main">
        <section className="panel" aria-labelledby="hd-factors-title">
          <header>
            <h2 id="hd-factors-title">Coupling factor by repository</h2>
            <p>Every analysis on one scale. Lower means classes change together less.</p>
          </header>
          {home.rows.length === 0 ? (
            <p className="pad muted">No completed analyses yet.</p>
          ) : (
            <div className="pad">
              <div className="hd-axis" aria-hidden="true">
                <span />
                <div className="hd-axis-scale">
                  <span>0</span>
                  <span>{axisText(home.axisMax)}</span>
                </div>
                <span />
              </div>
              <ul className="hd-list">
                {home.rows.map((row) => (
                  <FactorRow key={row.source} row={row} axisMax={home.axisMax} />
                ))}
              </ul>
            </div>
          )}
        </section>

        <section className="panel" aria-labelledby="hd-recent-title">
          <header>
            <h2 id="hd-recent-title">Recent analyses</h2>
          </header>
          {home.recent.length === 0 ? (
            <p className="pad muted">No analyses yet.</p>
          ) : (
            <ul className="hd-recent">
              {home.recent.map((run) => (
                <li className="hd-recent-item" key={run.id}>
                  <div className="hd-recent-main">
                    <div className="hd-recent-top">
                      {run.done ? (
                        <Link to={`/runs/${encodeURIComponent(run.id)}`} className="hd-recent-name">
                          {run.name}
                        </Link>
                      ) : (
                        <span className="hd-recent-name">{run.name}</span>
                      )}
                      <span className={TAG_CLASS[run.status]}>{run.status}</span>
                    </div>
                    {run.error && (
                      <p className="hd-error xs" title={run.error}>
                        {run.error}
                      </p>
                    )}
                  </div>
                  <time className="hd-when xs muted" dateTime={run.when}>
                    {formatWhen(run.when)}
                  </time>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>
    </div>
  );
}
