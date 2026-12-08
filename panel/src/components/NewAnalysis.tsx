import { useEffect, useId, useRef, useState, type FormEvent } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { cancelJob, getJob, submitJob, type Job, type JobStatus } from "../services/api.js";

const POLL_MS = 1500;
/** Consecutive failed status reads tolerated before the analysis is given up on. */
const MAX_POLL_RETRIES = 3;

const STEPS: { status: JobStatus; label: string }[] = [
  { status: "QUEUED", label: "Queued" },
  { status: "CLONING", label: "Cloning" },
  { status: "ANALYZING", label: "Analyzing" },
  { status: "DONE", label: "Done" },
];

type Failure = { kind: "failed" | "error" | "cancelled"; message: string };

function errorMessage(err: unknown, fallback: string): string {
  return err instanceof Error ? err.message : fallback;
}

export interface NewAnalysisProps {
  /** Called when a job finishes or fails, so the repository list can be read again. */
  onJobsChanged: () => void;
  /** The larger field used in the empty state. */
  large?: boolean;
}

/**
 * Starts an analysis of a local directory or git URL and follows it until it is DONE (then opens it)
 * or ends in FAILED or CANCELLED. A job named in the router state `watchJobId` is followed without a submit.
 */
export default function NewAnalysis({ onJobsChanged, large = false }: NewAnalysisProps) {
  const navigate = useNavigate();
  const location = useLocation();
  const inputId = useId();
  const [source, setSource] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [watching, setWatching] = useState<string | null>(null);
  const [stage, setStage] = useState<JobStatus | null>(null);
  const [cancelling, setCancelling] = useState(false);
  const [failure, setFailure] = useState<Failure | null>(null);

  // Set false on unmount so in-flight requests and the pending poll never touch state afterwards.
  const aliveRef = useRef(false);
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const pollFailuresRef = useRef(0);
  // The job id being watched now; a reply for any other id is stale and must not restart polling.
  const watchRef = useRef<string | null>(null);

  useEffect(() => {
    aliveRef.current = true;
    return () => {
      aliveRef.current = false;
      stopTimer();
    };
  }, []);

  function stopTimer() {
    if (timerRef.current !== null) clearTimeout(timerRef.current);
    timerRef.current = null;
  }

  function stopWatching() {
    stopTimer();
    watchRef.current = null;
    setWatching(null);
    setStage(null);
  }

  function failWith(next: Failure) {
    stopWatching();
    setFailure(next);
  }

  /** Acts on a status read: finish, fail, or keep polling. */
  function handleJob(job: Job) {
    if (job.status === "DONE") {
      stopWatching();
      onJobsChanged();
      navigate(`/runs/${encodeURIComponent(job.id)}`);
    } else if (job.status === "FAILED") {
      failWith({ kind: "failed", message: job.error ?? "Analysis failed" });
      onJobsChanged();
    } else if (job.status === "CANCELLED") {
      failWith({ kind: "cancelled", message: "Analysis cancelled." });
      onJobsChanged();
    } else {
      setStage(job.status);
      poll(job.id);
    }
  }

  function poll(id: string) {
    timerRef.current = setTimeout(async () => {
      timerRef.current = null;
      let job: Job;
      try {
        job = await getJob(id);
        pollFailuresRef.current = 0;
      } catch (err) {
        if (!aliveRef.current || watchRef.current !== id) return;
        pollFailuresRef.current += 1;
        if (pollFailuresRef.current <= MAX_POLL_RETRIES) {
          poll(id);
          return;
        }
        failWith({ kind: "error", message: errorMessage(err, "Failed to read job status") });
        onJobsChanged();
        return;
      }
      if (!aliveRef.current || watchRef.current !== id) return;
      handleJob(job);
    }, POLL_MS);
  }

  function startWatching(id: string, initial: JobStatus | null) {
    stopTimer();
    pollFailuresRef.current = 0;
    setFailure(null);
    watchRef.current = id;
    setWatching(id);
    setStage(initial);
    poll(id);
  }

  // Re-analyze from the Shell and Retry from the repository list hand a job over through router state.
  // Starting the watch is a sync with that navigation, so the state set here is intended. The state is then
  // cleared so that a reload does not follow the same job again. Runs once per navigation (location.key).
  // oxlint-disable-next-line react/set-state-in-effect
  useEffect(() => {
    const id = (location.state as { watchJobId?: unknown } | null)?.watchJobId;
    if (typeof id === "string" && id !== "") {
      startWatching(id, null);
      navigate(location.pathname, { replace: true });
    }
  // oxlint-disable-next-line react-hooks/exhaustive-deps -- only location.key should re-run this
  }, [location.key]);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const trimmed = source.trim();
    if (trimmed === "" || submitting || watching !== null) return;
    setFailure(null);
    setSubmitting(true);
    try {
      const job = await submitJob(trimmed);
      if (!aliveRef.current) return;
      setSubmitting(false);
      startWatching(job.id, job.status);
    } catch (err) {
      if (!aliveRef.current) return;
      setSubmitting(false);
      setFailure({ kind: "error", message: errorMessage(err, "Failed to submit job") });
    }
  }

  async function handleCancel() {
    if (watching === null || cancelling) return;
    const id = watching;
    setCancelling(true);
    stopTimer();
    try {
      const job = await cancelJob(id);
      if (!aliveRef.current) return;
      setCancelling(false);
      if (watchRef.current !== id) return;
      handleJob(job);
    } catch (err) {
      if (!aliveRef.current) return;
      setCancelling(false);
      if (watchRef.current !== id) return;
      setFailure({ kind: "error", message: errorMessage(err, "Failed to cancel job") });
      // The job may have finished meanwhile; keep following it.
      poll(id);
    }
  }

  const running = submitting || watching !== null;
  const current = stage === null ? 0 : STEPS.findIndex((step) => step.status === stage);

  return (
    <div className="entry">
      <form onSubmit={handleSubmit} className="entry-form">
        <label htmlFor={inputId} className="xs muted">Local directory or git URL</label>
        <div className="entry-row">
          <div className={`field${large ? " lg" : ""}`}>
            <input
              id={inputId}
              type="text"
              value={source}
              disabled={running}
              placeholder="/path/to/repo or https://github.com/org/repo.git"
              onChange={(e) => setSource(e.target.value)}
            />
          </div>
          <button type="submit" className={`btn primary${large ? " big" : ""}`} disabled={running || source.trim() === ""}>
            Analyze
          </button>
        </div>
      </form>

      {watching !== null && (
        <div className="watch">
          <ol className="stepper" aria-label="Analysis progress">
            {STEPS.map((step, i) => {
              const isDone = i < current;
              const isCurrent = i === current;
              return (
                <li
                  key={step.status}
                  className={`step${isDone ? " done" : ""}${isCurrent ? " cur" : ""}`}
                  aria-current={isCurrent ? "step" : undefined}
                >
                  <span className="n" aria-hidden="true">
                    {isDone && (
                      <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={3} strokeLinecap="round" strokeLinejoin="round">
                        <path d="m5 12 5 5 9-10" />
                      </svg>
                    )}
                  </span>
                  {step.label}
                </li>
              );
            })}
          </ol>
          <div className="watch-foot">
            <p className="muted xs">Opens automatically when finished.</p>
            <button type="button" className="btn ghost" disabled={cancelling} onClick={() => void handleCancel()}>
              Cancel
            </button>
          </div>
        </div>
      )}

      {failure !== null && (
        <div role="alert" className="bad">
          {failure.kind === "failed" ? `Failed: ${failure.message}` : failure.kind === "error" ? `Error: ${failure.message}` : failure.message}
        </div>
      )}
    </div>
  );
}
