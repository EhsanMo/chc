import type { RunSummary } from "../services/api.js";
import { runLabel } from "./overviewModel.js";
import { activityTime, latestFactor, statusLabel, type Repo, type StatusLabel } from "./repos.js";

/** Axis steps for the coupling factor, smallest first. Above 1 the axis rounds up to the next integer. */
const AXIS_STEPS = [0.02, 0.05, 0.1, 0.2, 0.25, 0.5, 1];

export interface HomePoint {
  runId: string;
  factor: number;
  label: string;
}

export interface HomeRow {
  name: string;
  source: string;
  /** The newest DONE run, which the row links to. */
  linkRunId: string | null;
  /** Known factors of the DONE runs, oldest to newest. */
  points: HomePoint[];
  /** Factor of the newest DONE run. Null when that run's factor is unknown. */
  latest: number | null;
  /** Change from the previous DONE run. Null when either factor is unknown. */
  delta: number | null;
  /** The newest point is the newest DONE run, so the accent dot belongs on it. */
  latestIsNewest: boolean;
  /** At least one DONE run has no summary loaded yet. */
  pending: boolean;
}

export interface RecentRun {
  id: string;
  name: string;
  status: StatusLabel;
  /** Finish time, or creation time while the run has not finished (ISO). */
  when: string;
  /** The error of a failed run, otherwise null. */
  error: string | null;
  done: boolean;
}

export interface HomeModel {
  stats: { repositories: number; runs: number; running: number; failed: number };
  rows: HomeRow[];
  axisMax: number;
  recent: RecentRun[];
}

const RECENT_LIMIT = 6;

/**
 * Dashboard figures for the home page. `summaries` maps a DONE run id to its summary:
 * undefined while loading, null when the load failed, and a summary otherwise.
 */
export function buildHome(repos: Repo[], summaries: ReadonlyMap<string, RunSummary | null>): HomeModel {
  let runs = 0;
  let running = 0;
  let failed = 0;
  const rows: HomeRow[] = [];
  const recent: { run: RecentRun; at: number }[] = [];

  for (const repo of repos) {
    runs += repo.runs.length;
    for (const run of repo.runs) {
      const status = statusLabel(run.status);
      if (status === "Running") running += 1;
      recent.push({
        run: {
          id: run.id,
          name: repo.name,
          status,
          when: activityTime(run),
          error: run.status === "FAILED" ? run.error : null,
          done: run.status === "DONE",
        },
        at: Date.parse(activityTime(run)) || 0,
      });
    }
    if (statusLabel(repo.latest.status) === "Failed") failed += 1;

    if (repo.doneRuns.length === 0) continue;

    const points: HomePoint[] = [];
    const factors = new Map<string, number>();
    let pending = false;
    for (const run of [...repo.doneRuns].reverse()) {
      const summary = summaries.get(run.id);
      if (summary === undefined) {
        pending = true;
        continue;
      }
      if (summary !== null && Number.isFinite(summary.couplingFactor)) {
        points.push({ runId: run.id, factor: summary.couplingFactor, label: runLabel(run) });
        factors.set(run.id, summary.couplingFactor);
      }
    }
    // latest and delta come from the two newest DONE runs, as in the repositories table.
    const { factor, delta } = latestFactor(repo, factors);
    const newestId = repo.doneRuns[0]!.id;
    rows.push({
      name: repo.name,
      source: repo.source,
      linkRunId: newestId,
      points,
      latest: factor,
      delta,
      latestIsNewest: points.length > 0 && points[points.length - 1]!.runId === newestId,
      pending,
    });
  }

  // Once every summary is loaded, rows with a known latest factor come first, highest first, and unknown ones last.
  // While any summary is pending, the rows keep the repositories' activity order so they do not jump around.
  if (!rows.some((row) => row.pending)) {
    rows.sort((a, b) => {
      if (a.latest === null || b.latest === null) return a.latest === null ? (b.latest === null ? 0 : 1) : -1;
      return b.latest - a.latest;
    });
  }

  let maxFactor: number | null = null;
  for (const row of rows) {
    for (const point of row.points) {
      if (maxFactor === null || point.factor > maxFactor) maxFactor = point.factor;
    }
  }

  return {
    stats: { repositories: repos.length, runs, running, failed },
    rows,
    axisMax: axisMaxFor(maxFactor),
    recent: recent
      .sort((a, b) => b.at - a.at)
      .slice(0, RECENT_LIMIT)
      .map((entry) => entry.run),
  };
}

function axisMaxFor(maxFactor: number | null): number {
  if (maxFactor === null) return 1;
  if (maxFactor > 1) return Math.ceil(maxFactor);
  return AXIS_STEPS.find((step) => step >= maxFactor) ?? 1;
}
