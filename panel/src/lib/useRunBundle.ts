import { useEffect, useState } from "react";
import { loadBundle } from "../services/api.js";
import type { Bundle } from "../types/bundle.js";

export type RunBundleState =
  | { status: "loading"; bundle: null; error: null; retry: () => void }
  | { status: "error"; bundle: null; error: string; retry: () => void }
  | { status: "ready"; bundle: Bundle; error: null; retry: () => void };

/** Bundles of loaded runs, kept for the page's lifetime so switching back to a run is instant. */
const cache = new Map<string, Bundle>();

/** Loads the artifacts of a DONE job, served from the module cache when already loaded. */
export function useRunBundle(jobId: string): RunBundleState {
  const [attempt, setAttempt] = useState(0);
  const [outcome, setOutcome] = useState<{ jobId: string; attempt: number; error: string | null } | null>(null);

  useEffect(() => {
    if (cache.has(jobId)) return;
    let alive = true;
    loadBundle(jobId).then(
      (bundle) => {
        if (!alive) return;
        cache.set(jobId, bundle);
        setOutcome({ jobId, attempt, error: null });
      },
      (err: unknown) => {
        if (!alive) return;
        setOutcome({ jobId, attempt, error: err instanceof Error ? err.message : "Failed to load analysis" });
      },
    );
    return () => {
      alive = false;
    };
  }, [jobId, attempt]);

  const retry = () => setAttempt((a) => a + 1);
  const cached = cache.get(jobId);
  if (cached) return { status: "ready", bundle: cached, error: null, retry };
  if (outcome !== null && outcome.jobId === jobId && outcome.attempt === attempt && outcome.error !== null) {
    return { status: "error", bundle: null, error: outcome.error, retry };
  }
  return { status: "loading", bundle: null, error: null, retry };
}
