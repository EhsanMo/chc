import { Fragment, useId, useMemo, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import {
  activityTime,
  filterRepos,
  formatWhen,
  groupRepos,
  latestFactor,
  statusLabel,
  TAG_CLASS,
  trendOf,
  type Repo,
  type RepoFilter,
} from "../lib/repos.js";
import { useSummaries } from "../lib/useSummaries.js";
import type { JobListState } from "../lib/useJobs.js";
import { submitJob, type Job, type RunSummary } from "../services/api.js";

export interface RepositoriesProps {
  state: JobListState;
  onRetry: () => void;
  /** Called after a retry starts a new job, so the list shows it. */
  onChanged: () => void;
}

const FILTERS: { value: RepoFilter; label: string }[] = [
  { value: "all", label: "All" },
  { value: "done", label: "Done" },
  { value: "failed", label: "Failed" },
];

function Sparkline({ values }: { values: number[] }) {
  const w = 76;
  const h = 24;
  const min = Math.min(...values);
  const range = Math.max(...values) - min || 1;
  const points = values.map((v, i) => {
    const x = 2 + (i * (w - 4)) / (values.length - 1);
    const y = h - 3 - ((v - min) / range) * (h - 6);
    return [x, y] as const;
  });
  const [lastX, lastY] = points[points.length - 1]!;
  const first = values[0]!.toFixed(2);
  const last = values[values.length - 1]!.toFixed(2);
  return (
    <svg className="spark" width={w} height={h} viewBox={`0 0 ${w} ${h}`} role="img" aria-label={`Coupling factor from ${first} to ${last} over ${values.length} runs`}>
      <polyline
        fill="none"
        stroke="var(--accent)"
        strokeWidth={1.6}
        strokeLinejoin="round"
        points={points.map(([x, y]) => `${x.toFixed(1)},${y.toFixed(1)}`).join(" ")}
      />
      <circle cx={lastX} cy={lastY} r={2.4} fill="var(--accent)" />
    </svg>
  );
}

/** Change from the previous run. Lower is better, so a negative change is shown as good. */
function Delta({ value }: { value: number }) {
  const rounded = value.toFixed(2);
  if (Number(rounded) === 0) return <span className="muted">0.00</span>;
  return <span className={value < 0 ? "good" : "bad"}>{value > 0 ? `+${rounded}` : rounded}</span>;
}

function factorText(summary: RunSummary | null | undefined): string {
  if (summary === undefined) return "…";
  if (summary === null || !Number.isFinite(summary.couplingFactor)) return "—";
  return summary.couplingFactor.toFixed(2);
}

function commitsText(summary: RunSummary | null | undefined): string {
  if (summary === undefined) return "…";
  if (summary === null) return "—";
  return summary.inputCommits.toLocaleString("en-US");
}

function errorMessage(err: unknown): string {
  return err instanceof Error ? err.message : "Failed to start analysis";
}

export default function Repositories({ state, onRetry, onChanged }: RepositoriesProps) {
  const navigate = useNavigate();
  const baseId = useId();
  const [query, setQuery] = useState("");
  const [filter, setFilter] = useState<RepoFilter>("all");
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(() => new Set());
  const [retrying, setRetrying] = useState<string | null>(null);
  const [retryError, setRetryError] = useState<{ jobId: string; message: string } | null>(null);

  const repos = useMemo(() => (state.status === "ready" ? groupRepos(state.jobs) : []), [state]);
  const visible = useMemo(() => filterRepos(repos, query, filter), [repos, query, filter]);
  const doneIds = useMemo(() => visible.flatMap((repo) => repo.doneRuns.map((run) => run.id)), [visible]);
  const summaries = useSummaries(doneIds);
  const factors = useMemo(() => {
    const map = new Map<string, number>();
    for (const [id, summary] of summaries) {
      if (summary !== null && Number.isFinite(summary.couplingFactor)) map.set(id, summary.couplingFactor);
    }
    return map;
  }, [summaries]);

  const counts: Record<RepoFilter, number> = {
    all: repos.length,
    done: repos.filter((repo) => statusLabel(repo.latest.status) === "Done").length,
    failed: repos.filter((repo) => statusLabel(repo.latest.status) === "Failed").length,
  };

  function toggle(source: string) {
    setExpanded((prev) => {
      const next = new Set(prev);
      if (next.has(source)) next.delete(source);
      else next.add(source);
      return next;
    });
  }

  /** Starts a new analysis of the run's source and hands it to the page's form to follow. */
  async function retry(run: Job) {
    setRetrying(run.id);
    setRetryError(null);
    try {
      const job = await submitJob(run.source);
      setRetrying(null);
      onChanged();
      navigate("/", { state: { watchJobId: job.id } });
    } catch (err) {
      setRetrying(null);
      setRetryError({ jobId: run.id, message: errorMessage(err) });
    }
  }

  if (state.status === "loading") {
    return (
      <section className="panel" aria-label="Repositories">
        <p className="pad muted" role="status">Loading repositories…</p>
      </section>
    );
  }

  if (state.status === "error") {
    return (
      <section className="panel" aria-label="Repositories">
        <div className="pad" style={{ display: "flex", gap: "0.9rem", alignItems: "center", flexWrap: "wrap" }}>
          <p role="alert" className="bad">Could not load analyses.</p>
          <button type="button" className="btn" onClick={onRetry}>Retry</button>
        </div>
      </section>
    );
  }

  const runCount = visible.reduce((sum, repo) => sum + repo.runs.length, 0);

  return (
    <section className="panel" aria-label="Repositories">
      <div className="toolbar">
        <div className="field">
          <input
            type="search"
            aria-label="Search repositories"
            placeholder="Search repositories"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        </div>
        <div className="chips" role="group" aria-label="Filter by status">
          {FILTERS.map((f) => (
            <button
              key={f.value}
              type="button"
              className={`chip${filter === f.value ? " on" : ""}`}
              aria-pressed={filter === f.value}
              onClick={() => setFilter(f.value)}
            >
              {f.label} <i>{counts[f.value]}</i>
            </button>
          ))}
        </div>
        <span className="sp muted xs">Select a repository to see all runs</span>
      </div>

      {visible.length === 0 ? (
        <p className="pad muted">No repositories match these filters.</p>
      ) : (
        <div className="scroll">
          <table className="tbl">
            <thead>
              <tr>
                <th>Repository</th>
                <th className="num">Runs</th>
                <th>Coupling trend</th>
                <th className="num">Latest factor</th>
                <th>Status</th>
                <th className="num">Last run</th>
              </tr>
            </thead>
            <tbody>
              {visible.map((repo, index) => (
                <RepoRows
                  key={repo.source}
                  repo={repo}
                  panelId={`${baseId}-${index}`}
                  open={expanded.has(repo.source)}
                  onToggle={() => toggle(repo.source)}
                  factors={factors}
                  summaries={summaries}
                  retrying={retrying}
                  retryError={retryError}
                  onRetry={(run) => void retry(run)}
                />
              ))}
            </tbody>
          </table>
        </div>
      )}

      <div className="tfoot">
        <span>
          {visible.length} {visible.length === 1 ? "repository" : "repositories"}, {runCount} {runCount === 1 ? "run" : "runs"}
        </span>
      </div>
    </section>
  );
}

interface RepoRowsProps {
  repo: Repo;
  panelId: string;
  open: boolean;
  onToggle: () => void;
  factors: ReadonlyMap<string, number>;
  summaries: ReadonlyMap<string, RunSummary | null>;
  retrying: string | null;
  retryError: { jobId: string; message: string } | null;
  onRetry: (run: Job) => void;
}

function RepoRows({ repo, panelId, open, onToggle, factors, summaries, retrying, retryError, onRetry }: RepoRowsProps) {
  const label = statusLabel(repo.latest.status);
  const trend = trendOf(repo, factors);
  const { factor, delta } = latestFactor(repo, factors);

  let trendCell;
  if (repo.doneRuns.length === 0) trendCell = <span className="muted xs">No completed runs</span>;
  else if (repo.doneRuns.length === 1) trendCell = <span className="muted xs">single run</span>;
  else if (trend.length < 2) trendCell = <span className="muted">—</span>;
  else trendCell = <Sparkline values={trend} />;

  return (
    <Fragment>
      <tr>
        <td>
          <button type="button" className="rowbtn" aria-expanded={open} aria-controls={open ? panelId : undefined} onClick={onToggle}>
            <svg className={`chev`} width={14} height={14} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.7} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <path d="m9 6 6 6-6 6" />
            </svg>
            <span>
              <b>{repo.name}</b>
              <span className="src">{repo.source}</span>
            </span>
          </button>
        </td>
        <td className="num">{repo.runs.length}</td>
        <td>{trendCell}</td>
        <td className="num">
          {factor === null ? (
            <span className="muted">—</span>
          ) : (
            <>
              <b style={{ fontWeight: 600 }}>{factor.toFixed(2)}</b>
              {delta !== null && (
                <div className="xs">
                  <Delta value={delta} />
                </div>
              )}
            </>
          )}
        </td>
        <td>
          <span className={TAG_CLASS[label]}>{label}</span>
        </td>
        <td className="num xs muted">
          <time dateTime={activityTime(repo.latest)}>{formatWhen(activityTime(repo.latest))}</time>
        </td>
      </tr>
      {open && (
        <tr>
          <td colSpan={6} className="runs-cell">
            <div id={panelId} className="runs-inner">
              <table className="runs-table">
                <thead>
                  <tr>
                    <th>Run</th>
                    <th className="num">Commits</th>
                    <th className="num">Coupling factor</th>
                    <th>Status</th>
                    <th></th>
                  </tr>
                </thead>
                <tbody>
                  {repo.runs.map((run) => {
                    const runLabel = statusLabel(run.status);
                    const summary = summaries.get(run.id);
                    const isDone = run.status === "DONE";
                    const canRetry = run.status === "FAILED" || run.status === "CANCELLED";
                    return (
                      <tr key={run.id}>
                        <td>
                          <time dateTime={activityTime(run)}>{formatWhen(activityTime(run))}</time>
                        </td>
                        <td className="num">{isDone ? commitsText(summary) : "—"}</td>
                        <td className="num">{isDone ? factorText(summary) : "—"}</td>
                        <td>
                          <span className={TAG_CLASS[runLabel]}>{runLabel}</span>
                          {run.status === "FAILED" && run.error && <span className="muted xs"> {run.error}</span>}
                          {retryError?.jobId === run.id && <div role="alert" className="bad xs">{retryError.message}</div>}
                        </td>
                        <td className="num">
                          {isDone && (
                            <Link className="link" to={`/runs/${encodeURIComponent(run.id)}`}>
                              Open
                            </Link>
                          )}
                          {canRetry && (
                            <button type="button" className="linkbtn" disabled={retrying !== null} onClick={() => onRetry(run)}>
                              Retry
                            </button>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          </td>
        </tr>
      )}
    </Fragment>
  );
}
