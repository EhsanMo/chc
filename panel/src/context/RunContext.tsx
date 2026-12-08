import { createContext, useContext } from "react";
import type { Job } from "../services/api.js";

export interface RunState {
  /** URL prefix for run-scoped links: `/runs/<id>` for a job, `/local` for loaded files, '' outside both. */
  base: string;
  jobId: string | null;
  /** The job behind the run; null for files loaded from disk. */
  job: Job | null;
  /** Finished runs of the same source, newest first. Empty for files loaded from disk. */
  runs: Job[];
}

export const RunContext = createContext<RunState>({ base: "", jobId: null, job: null, runs: [] });

export function useRun(): RunState {
  return useContext(RunContext);
}

/** Prefixes the current run's base to an in-app path, which must start with '/'. */
export function useRunLink(): (path: string) => string {
  const { base } = useRun();
  return (path) => `${base}${path}`;
}
