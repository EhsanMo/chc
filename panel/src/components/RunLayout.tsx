import { useEffect, useState, type ReactNode } from "react";
import { Link, Navigate, Outlet, useParams } from "react-router-dom";
import { DataContext } from "../context/DataContext.js";
import { RunContext, type RunState } from "../context/RunContext.js";
import { useRunBundle } from "../lib/useRunBundle.js";
import { getJob, listJobs, type Job } from "../services/api.js";
import type { Bundle } from "../types/bundle.js";
import { Shell } from "./Shell.js";

type MetaResult = { key: string; job: Job; runs: Job[] } | { key: string; error: string };

const LOCAL_RUN: RunState = { base: "/local", jobId: null, job: null, runs: [] };

function message(err: unknown, fallback: string): string {
  return err instanceof Error ? err.message : fallback;
}

/** Finished runs of the same source, newest first. */
function siblingRuns(list: Job[], job: Job): Job[] {
  return list
    .filter((j) => j.source === job.source && j.status === "DONE")
    .sort((a, b) => (b.finishedAt ?? b.createdAt).localeCompare(a.finishedAt ?? a.createdAt));
}

/** The job row and its sibling runs. The run list is best effort: if it cannot be read, only this run is listed. */
function useRunMeta(jobId: string) {
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<MetaResult | null>(null);
  const key = `${jobId}#${attempt}`;

  useEffect(() => {
    let alive = true;
    Promise.all([getJob(jobId), listJobs().catch(() => null)]).then(
      ([job, list]) => {
        if (alive) setResult({ key, job, runs: list === null ? [job] : siblingRuns(list, job) });
      },
      (err: unknown) => {
        if (alive) setResult({ key, error: message(err, "Failed to read job status") });
      },
    );
    return () => {
      alive = false;
    };
  }, [jobId, key]);

  return {
    current: result !== null && result.key === key ? result : null,
    retry: () => setAttempt((a) => a + 1),
  };
}

function Centered({ children }: { children: ReactNode }) {
  return <main className="page">{children}</main>;
}

/** Route layout for `/runs/:jobId/*`: loads the run, then renders the shell around its pages. */
export function RunLayout() {
  const { jobId = "" } = useParams();
  const bundle = useRunBundle(jobId);
  const meta = useRunMeta(jobId);
  const base = `/runs/${encodeURIComponent(jobId)}`;

  const current = meta.current;
  const failure = bundle.status === "error" ? bundle.error : current !== null && "error" in current ? current.error : null;
  if (failure !== null) {
    return (
      <Centered>
        <div className="panel pad stack" style={{ maxWidth: 560 }}>
          <p role="alert">{failure}</p>
          <div style={{ display: "flex", gap: "0.6rem" }}>
            <button type="button" className="btn primary" onClick={() => { bundle.retry(); meta.retry(); }}>
              Retry
            </button>
            <Link className="btn" to="/">Back to repositories</Link>
          </div>
        </div>
      </Centered>
    );
  }

  if (bundle.status !== "ready" || current === null || "error" in current) {
    return <Centered><p role="status" className="muted">Loading analysis…</p></Centered>;
  }

  return (
    <DataContext.Provider value={bundle.bundle}>
      <RunContext.Provider value={{ base, jobId, job: current.job, runs: current.runs }}>
        <Shell>
          <Outlet />
        </Shell>
      </RunContext.Provider>
    </DataContext.Provider>
  );
}

/** Route layout for `/local/*`: the files loaded on the home page. Without them there is nothing to show. */
export function LocalLayout({ bundle }: { bundle: Bundle | null }) {
  if (bundle === null) return <Navigate to="/" replace />;
  return (
    <DataContext.Provider value={bundle}>
      <RunContext.Provider value={LOCAL_RUN}>
        <Shell>
          <Outlet />
        </Shell>
      </RunContext.Provider>
    </DataContext.Provider>
  );
}
