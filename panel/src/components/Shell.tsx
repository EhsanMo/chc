import { useState, type ReactNode } from "react";
import { Link, NavLink, useLocation, useNavigate } from "react-router-dom";
import { useRun, useRunLink } from "../context/RunContext.js";
import { submitJob } from "../services/api.js";
import { formatWhen, repoName } from "../lib/repos.js";

type IconName = "grid" | "flame" | "list" | "graph" | "box" | "sort" | "bars" | "repo" | "down" | "right" | "refresh" | "bulb";

const ICONS: Record<IconName, ReactNode> = {
  grid: (
    <>
      <rect x="3" y="3" width="7" height="7" rx="1.2" />
      <rect x="14" y="3" width="7" height="7" rx="1.2" />
      <rect x="3" y="14" width="7" height="7" rx="1.2" />
      <rect x="14" y="14" width="7" height="7" rx="1.2" />
    </>
  ),
  flame: <path d="M12 3c.8 3.2 5 5 5 10a5 5 0 0 1-10 0c0-2 .9-3.2 2-4 0 2 .8 3 2 3 0-3-1-6 1-9z" />,
  list: <path d="M8 6h13M8 12h13M8 18h13M3.5 6h.01M3.5 12h.01M3.5 18h.01" />,
  graph: (
    <>
      <circle cx="6" cy="12" r="2.6" />
      <circle cx="18" cy="6" r="2.6" />
      <circle cx="18" cy="18" r="2.6" />
      <path d="m8.3 10.8 7.4-3.6M8.3 13.2l7.4 3.6" />
    </>
  ),
  box: <path d="M12 3 3 7.5v9L12 21l9-4.5v-9zM3 7.5l9 4.5 9-4.5M12 12v9" />,
  sort: <path d="m8 10 4-4 4 4M8 14l4 4 4-4" />,
  bars: <path d="M5 20V10M12 20V4M19 20v-7" />,
  repo: <path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" />,
  down: <path d="m6 9 6 6 6-6" />,
  right: <path d="m9 6 6 6-6 6" />,
  refresh: <path d="M20 11a8 8 0 1 0-2.3 5.7M20 4.5V11h-6.5" />,
  bulb: <path d="M9 18h6M10 21h4M12 3a6 6 0 0 0-3.6 10.8c.6.5.9 1.2.9 2V16h5.4v-.2c0-.8.3-1.5.9-2A6 6 0 0 0 12 3z" />,
};

function Icon({ name, size = 16, className }: { name: IconName; size?: number; className?: string }) {
  return (
    <svg
      className={className}
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.7}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {ICONS[name]}
    </svg>
  );
}

/** Analysis sections in the rail. Hotspots also stays active on its Patterns tab (hotspots/patterns). */
const ANALYSIS: { path: string; label: string; icon: IconName }[] = [
  { path: "/", label: "Overview", icon: "grid" },
  { path: "/advice", label: "Advice", icon: "bulb" },
  { path: "/hotspots", label: "Hotspots", icon: "flame" },
  { path: "/ranking", label: "Ranking", icon: "list" },
  { path: "/graph", label: "Graph", icon: "graph" },
  { path: "/packages", label: "Packages", icon: "box" },
];

/** Reference pages that the single "Metrics" rail entry stands for. */
const METRICS_SECTIONS = ["class-metrics", "clients", "cocc", "scorecard"];

const PAGE_TITLES: Record<string, string> = {
  "": "Overview",
  hotspots: "Hotspots",
  ranking: "Ranking",
  advice: "Advice",
  graph: "Graph",
  packages: "Packages",
  "class-metrics": "Metrics",
  clients: "Client profiles",
  cocc: "CoCC",
  scorecard: "Scorecard",
};

/** The CHC brand mark and name, shared by the rail and the home top bar. */
export function Brand() {
  return (
    <div className="brand">
      <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#7d9dff" strokeWidth={2} strokeLinecap="round" aria-hidden="true">
        <circle cx="7" cy="7" r="3" />
        <circle cx="17" cy="17" r="3" />
        <path d="M9.5 9.5l5 5" />
        <path d="M17 5v4M15 7h4" stroke="#fff" />
      </svg>
      CHC
    </div>
  );
}

/** Frame for every analysis page: rail, top bar with run controls, and the page in <main>. */
export function Shell({ children }: { children: ReactNode }) {
  const { base, jobId, job, runs } = useRun();
  const link = useRunLink();
  const { pathname } = useLocation();
  const navigate = useNavigate();
  const [submitting, setSubmitting] = useState(false);
  const [analyzeError, setAnalyzeError] = useState<string | null>(null);

  const local = job === null;
  const sub = pathname.slice(base.length);
  const section = sub.split("/")[1] ?? "";
  const onMetrics = METRICS_SECTIONS.includes(section);
  const title = PAGE_TITLES[section] ?? "";
  const name = job ? repoName(job.source) : "Local files";

  function switchRun(id: string) {
    navigate(`/runs/${encodeURIComponent(id)}${sub}`);
  }

  async function reanalyze() {
    if (job === null || submitting) return;
    setSubmitting(true);
    setAnalyzeError(null);
    try {
      const started = await submitJob(job.source);
      navigate("/", { state: { watchJobId: started.id } });
    } catch (err) {
      setAnalyzeError(err instanceof Error ? err.message : "Failed to start analysis");
      setSubmitting(false);
    }
  }

  return (
    <div className="app">
      <a className="skip" href="#main">Skip to content</a>
      <aside className="rail">
        <Brand />
        <Link className="repo-switch" to="/" title="Switch repository">
          <Icon name="repo" size={18} />
          <div className="t">
            <b>{name}</b>
            <span>{job ? job.source : "Local output files"}</span>
          </div>
          <Icon name="down" size={14} />
        </Link>
        <nav aria-label="Sections">
          <div className="navgroup">
            <h4>Analysis</h4>
            {ANALYSIS.map((item) => (
              <NavLink
                key={item.path}
                to={item.path === "/" ? base : link(item.path)}
                end={item.path === "/"}
                className={({ isActive }) => `item${isActive ? " on" : ""}`}
              >
                <Icon name={item.icon} />
                {item.label}
              </NavLink>
            ))}
          </div>
          <div className="navgroup">
            <h4>Reference</h4>
            <Link
              to={link("/class-metrics")}
              className={`item${onMetrics ? " on" : ""}`}
              aria-current={onMetrics ? "page" : undefined}
            >
              <Icon name="bars" />
              Metrics
            </Link>
          </div>
        </nav>
        <div className="foot">
          <span className="dot" aria-hidden="true" />
          <span>
            {local
              ? "Loaded from files"
              : job.finishedAt
                ? `Finished ${formatWhen(job.finishedAt)}`
                : "Finish time unknown"}
          </span>
        </div>
      </aside>

      <div className="content">
        <div className="topbar">
          <nav className="crumbs" aria-label="Breadcrumb">
            <Link to="/">Repositories</Link>
            <Icon name="right" size={12} />
            <Link to={base}>{name}</Link>
            <Icon name="right" size={12} />
            <span className="here" aria-current="page">{title}</span>
          </nav>
          <div className="right">
            {!local && runs.length > 1 && (
              <>
                <label className="xs muted" htmlFor="run-select">Run</label>
                <select id="run-select" className="btn" value={jobId ?? ""} onChange={(e) => switchRun(e.target.value)}>
                  {runs.map((r) => (
                    <option key={r.id} value={r.id}>
                      {formatWhen(r.finishedAt ?? r.createdAt)}
                    </option>
                  ))}
                </select>
              </>
            )}
            {!local && (
              <button type="button" className="btn primary" disabled={submitting} onClick={() => void reanalyze()}>
                <Icon name="refresh" size={15} />
                Re-analyze
              </button>
            )}
            {analyzeError !== null && <span role="alert" className="xs bad">{analyzeError}</span>}
          </div>
        </div>
        <main id="main" className="page" tabIndex={-1}>
          {children}
        </main>
      </div>
    </div>
  );
}
