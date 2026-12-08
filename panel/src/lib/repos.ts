import type { Job, JobStatus } from "../services/api.js";

/** Repository name from a local path or git URL: last segment without a trailing .git. Falls back to the source. */
export function repoName(source: string): string {
  const last = source.replace(/[/\\]+$/, "").split(/[/\\]/).pop() ?? "";
  return last.replace(/\.git$/, "") || source;
}

/** Local date and time of an ISO timestamp. */
export function formatWhen(iso: string): string {
  return new Date(iso).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
}

export type StatusLabel = "Done" | "Failed" | "Cancelled" | "Running";

/** Class of the status tag for each label. */
export const TAG_CLASS: Record<StatusLabel, string> = {
  Done: "tag ok",
  Failed: "tag high",
  Cancelled: "tag low",
  Running: "tag run",
};

export function statusLabel(status: JobStatus): StatusLabel {
  switch (status) {
    case "DONE":
      return "Done";
    case "FAILED":
      return "Failed";
    case "CANCELLED":
      return "Cancelled";
    case "QUEUED":
    case "CLONING":
    case "ANALYZING":
      return "Running";
  }
}

/** When a job last changed: its finish time, or its creation time while it has not finished. */
export function activityTime(job: Job): string {
  return job.finishedAt ?? job.createdAt;
}

/** Newest first. Unparsable timestamps sort as the oldest. */
function byActivityDesc(a: Job, b: Job): number {
  return (Date.parse(activityTime(b)) || 0) - (Date.parse(activityTime(a)) || 0);
}

export interface Repo {
  name: string;
  source: string;
  /** Every run of this source, newest first. */
  runs: Job[];
  /** The DONE runs, newest first. */
  doneRuns: Job[];
  /** The newest run, whatever its status. */
  latest: Job;
}

/** Groups jobs by source. Repositories are sorted by their latest activity, newest first. */
export function groupRepos(jobs: Job[]): Repo[] {
  const bySource = new Map<string, Job[]>();
  for (const job of jobs) {
    const list = bySource.get(job.source);
    if (list) list.push(job);
    else bySource.set(job.source, [job]);
  }
  const repos: Repo[] = [];
  for (const [source, list] of bySource) {
    const runs = list.slice().sort(byActivityDesc);
    repos.push({
      name: repoName(source),
      source,
      runs,
      doneRuns: runs.filter((run) => run.status === "DONE"),
      latest: runs[0]!,
    });
  }
  return repos.sort((a, b) => byActivityDesc(a.latest, b.latest));
}

/** Finite factors of a repo's DONE runs, oldest to newest. Runs without a known factor are left out. */
export function trendOf(repo: Repo, factors: ReadonlyMap<string, number>): number[] {
  const out: number[] = [];
  for (const run of repo.doneRuns) {
    const factor = factors.get(run.id);
    if (factor !== undefined && Number.isFinite(factor)) out.push(factor);
  }
  return out.reverse();
}

/**
 * Factor of the newest DONE run and its change from the previous DONE run.
 * Either value is null when its factor is not known, so a failed summary never shows as a number.
 */
export function latestFactor(repo: Repo, factors: ReadonlyMap<string, number>): { factor: number | null; delta: number | null } {
  const latest = repo.doneRuns[0];
  const previous = repo.doneRuns[1];
  const factor = latest ? (factors.get(latest.id) ?? null) : null;
  const before = previous ? (factors.get(previous.id) ?? null) : null;
  if (factor === null || before === null) return { factor, delta: null };
  return { factor, delta: factor - before };
}

export type RepoFilter = "all" | "done" | "failed";

/** Repositories whose name or source contains the query (case-insensitive) and whose latest status matches the filter. */
export function filterRepos(repos: Repo[], query: string, filter: RepoFilter): Repo[] {
  const needle = query.trim().toLowerCase();
  return repos.filter((repo) => {
    const label = statusLabel(repo.latest.status);
    if (filter === "done" && label !== "Done") return false;
    if (filter === "failed" && label !== "Failed") return false;
    if (needle === "") return true;
    return repo.name.toLowerCase().includes(needle) || repo.source.toLowerCase().includes(needle);
  });
}
