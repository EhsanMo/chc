import { useCallback, useEffect, useState } from "react";
import { listJobs, type Job } from "../services/api.js";

export type JobListState = { status: "loading" } | { status: "error" } | { status: "ready"; jobs: Job[] };

/** The job list from chc serve. `reload` reads it again. */
export function useJobs(): { state: JobListState; reload: () => void } {
  const [state, setState] = useState<JobListState>({ status: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let alive = true;
    listJobs().then(
      (jobs) => {
        if (alive) setState({ status: "ready", jobs });
      },
      () => {
        if (alive) setState({ status: "error" });
      },
    );
    return () => {
      alive = false;
    };
  }, [attempt]);

  const reload = useCallback(() => setAttempt((a) => a + 1), []);
  return { state, reload };
}
