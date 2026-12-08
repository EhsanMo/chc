import { useState } from "react";
import { useNavigate } from "react-router-dom";
import FileUpload from "../components/FileUpload.js";
import HomeDashboard from "../components/HomeDashboard.js";
import NewAnalysis from "../components/NewAnalysis.js";
import Repositories from "../components/Repositories.js";
import { Brand } from "../components/Shell.js";
import { useJobs } from "../lib/useJobs.js";
import type { Bundle } from "../types/bundle.js";

interface HomePageProps {
  /** Receives bundles read from files so they survive navigation to /local. */
  onLocalLoad: (bundle: Bundle) => void;
}

/** Repositories screen: start an analysis, pick a repository's run, or open output files. There is no rail here. */
export function HomePage({ onLocalLoad }: HomePageProps) {
  const navigate = useNavigate();
  const { state, reload } = useJobs();
  const [filesOpen, setFilesOpen] = useState(false);
  const empty = state.status === "ready" && state.jobs.length === 0;

  const filesToggle = (
    <button type="button" className="linkbtn" aria-expanded={filesOpen} aria-controls="output-files" onClick={() => setFilesOpen((open) => !open)}>
      Open an output directory
    </button>
  );

  return (
    <div className="home">
      <a className="skip" href="#main">Skip to content</a>
      <header className="topbar">
        <Brand />
        <nav className="crumbs" aria-label="Breadcrumb">
          <span className="here" aria-current="page">Repositories</span>
        </nav>
      </header>
      <main id="main" className="page" tabIndex={-1}>
        <div className="pagehead">
          <div>
            <h1>Repositories</h1>
            <p>
              {empty
                ? "Analyze a repository to see how tightly its classes change together."
                : "Pick a repository to see its analyses, or analyze a new path or git URL."}
            </p>
          </div>
        </div>

        {!empty && state.status === "ready" && <HomeDashboard jobs={state.jobs} />}

        {/* One position for the form in both states, so a job in progress survives the list changing from empty. */}
        <section className="panel" style={{ marginBottom: empty ? undefined : "1rem" }}>
          <div className={empty ? "empty" : "pad"}>
            {empty ? <h2>No analyses yet</h2> : <h2 className="form-title">New analysis</h2>}
            {empty ? (
              <p>Paste a local path or git URL to run your first analysis. Results stay on this machine.</p>
            ) : (
              <p className="muted xs">A local directory or an http(s) git URL. The analysis runs on this machine.</p>
            )}
            <NewAnalysis large={empty} onJobsChanged={reload} />
            {empty && <p className="xs">Already have audit output? {filesToggle}</p>}
          </div>
        </section>

        {!empty && <Repositories state={state} onRetry={reload} onChanged={reload} />}
        {!empty && <p className="xs muted quiet">Already have audit output? {filesToggle}</p>}

        {filesOpen && (
          <section className="panel" id="output-files" aria-labelledby="output-files-title" style={{ marginTop: "1rem" }}>
            <div className="pad">
              <h2 id="output-files-title">Load output files</h2>
              <p className="muted xs" style={{ margin: "0.25rem 0 0.9rem" }}>
                The page reads the files in this browser. Nothing is sent to chc serve.
              </p>
              <FileUpload
                onLoad={(bundle) => {
                  onLocalLoad(bundle);
                  navigate("/local");
                }}
              />
            </div>
          </section>
        )}
      </main>
    </div>
  );
}
