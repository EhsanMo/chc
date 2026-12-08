import { useRunLink } from "../context/RunContext.js";
import { Link, useParams, useSearchParams } from "react-router-dom";
import { useData } from "../context/DataContext.js";
import { MethodCallTable } from "../components/MethodCallTable.js";
import { PairMetricsTab } from "../components/PairMetricsTab.js";
import { Crumbs, KpiBand, NotFound } from "../components/DetailParts.js";
import { classOf, pairView } from "../lib/aggregations.js";
import { graphEdgeHref } from "../lib/detailView.js";
import { methodsFor } from "../lib/graphModel.js";
import { sig } from "../lib/pairMetrics.js";
import { toNum } from "../lib/parseReport.js";
import "./detail.css";
import "./hotspots.css";

type PairTab = "overview" | "metrics";

/** `?tab=metrics` selects the Metrics tab; anything else (or no param) is Overview. */
function tabFrom(search: URLSearchParams): PairTab {
  return search.get("tab") === "metrics" ? "metrics" : "overview";
}

export function PairDetail() {
  const { packageName, className, serverFqn } = useParams<{
    packageName: string;
    className: string;
    serverFqn: string;
  }>();
  const [searchParams] = useSearchParams();
  const tab = tabFrom(searchParams);
  const bundle = useData();
  const link = useRunLink();
  const decodedPkg = decodeURIComponent(packageName ?? "");
  const decodedClass = decodeURIComponent(className ?? "");
  const decodedServer = decodeURIComponent(serverFqn ?? "");

  if (!bundle) return null;

  const classPath = link(`/packages/${encodeURIComponent(decodedPkg)}/classes/${encodeURIComponent(decodedClass)}`);
  const pair = pairView(bundle).find((p) => p.client === decodedClass && p.server === decodedServer);

  if (!pair) {
    return (
      <div>
        <Crumbs
          items={[
            { label: "Packages", to: link("/packages") },
            { label: decodedPkg, to: link(`/packages/${encodeURIComponent(decodedPkg)}`) },
            { label: decodedClass, to: classPath },
            { label: decodedServer },
          ]}
        />
        <NotFound title="Pair not found" backTo={classPath} backLabel="← Back to the class" />
      </div>
    );
  }

  const { report, ranking } = pair;
  const callSites = methodsFor(bundle.methods ?? [], pair.client, pair.server);

  /** Keeps the other query params; only the tab param changes. Relative to the current path, so run scope is kept. */
  const tabTo = (next: PairTab) => {
    const params = new URLSearchParams(searchParams);
    if (next === "metrics") params.set("tab", "metrics");
    else params.delete("tab");
    const qs = params.toString();
    return { search: qs ? `?${qs}` : "" };
  };

  return (
    <div>
      <Crumbs
        items={[
          { label: "Packages", to: link("/packages") },
          { label: decodedPkg, to: link(`/packages/${encodeURIComponent(decodedPkg)}`) },
          { label: decodedClass, to: classPath },
          { label: classOf(pair.server) },
        ]}
      />
      <div className="pagehead">
        <div>
          <h1 className="mono dt-fq">
            {pair.client} <span className="muted">→</span> {pair.server}
          </h1>
          <p>{`Relationship: ${pair.relationshipKind}`}</p>
        </div>
        <Link
          to={graphEdgeHref(link("/graph"), pair.client, pair.server)}
          className="btn"
        >
          Show in graph
        </Link>
      </div>

      <KpiBand
        label="Pair ranking"
        items={[
          { label: "Score", value: ranking?.score != null ? ranking.score.toFixed(3) : "—" },
          {
            label: "Pooled rank",
            value: ranking?.pooledRank ?? "—",
            sub: bundle.ranking ? `of ${bundle.ranking.rows.length} pairs` : undefined,
          },
          {
            label: "Within client",
            value: ranking?.withinClientRank ?? "—",
            sub: ranking ? `of ${ranking.clientPairs} pairs for this client` : undefined,
          },
          { label: "Support", value: report?.support ?? "—" },
        ]}
      />

      <nav className="tabs dt-tabs" aria-label="Pair views">
        <Link
          to={tabTo("overview")}
          aria-current={tab === "overview" ? "page" : undefined}
          className={tab === "overview" ? "on" : undefined}
        >
          Overview
        </Link>
        <Link
          to={tabTo("metrics")}
          aria-current={tab === "metrics" ? "page" : undefined}
          className={tab === "metrics" ? "on" : undefined}
        >
          Metrics
        </Link>
      </nav>

      <div>
      {tab === "metrics" ? (
        <PairMetricsTab pair={pair} />
      ) : (
        <>
        <div className="dt-two">
          <section className="panel">
            <header>
              <h3>Measures</h3>
            </header>
            <dl className="def">
              <dt>usedApiSurfaceSize</dt>
              <dd>{pair.usedApiSurfaceSize}</dd>
              <dt>implAccessRatio</dt>
              <dd>{sig(toNum(pair.implAccessRatio))}</dd>
              <dt>ICP</dt>
              <dd>{pair.icp}</dd>
              <dt>CM</dt>
              <dd>{pair.cm}</dd>
              <dt>CA</dt>
              <dd>{pair.ca}</dd>
              <dt>MPC</dt>
              <dd>{pair.mpc}</dd>
              <dt>DAC</dt>
              <dd>{pair.dac}</dd>
              <dt>dependencyKinds</dt>
              <dd>{pair.dependencyKinds.join(", ")}</dd>
              <dt>CoCC</dt>
              <dd>{sig(pair.cocc)}</dd>
              <dt>instabilityFactor</dt>
              <dd>{sig(toNum(pair.instabilityFactor))}</dd>
            </dl>
          </section>

          <div className="stack">
            {report && (
              <section className="panel">
                <header>
                  <h3>Co-change history (report.json)</h3>
                </header>
                <dl className="def">
                  <dt>headlineWindow</dt>
                  <dd>{report.headlineWindow}</dd>
                  <dt>support</dt>
                  <dd>{report.support}</dd>
                  <dt>confClientToServer</dt>
                  <dd>{sig(report.confClientToServer)}</dd>
                  <dt>confServerToClient</dt>
                  <dd>{sig(report.confServerToClient)}</dd>
                  <dt>lift</dt>
                  <dd>{sig(toNum(report.lift))}</dd>
                  <dt>pValue</dt>
                  <dd>{sig(toNum(report.pValue))}</dd>
                </dl>
              </section>
            )}

            {ranking && (
              <section className="panel">
                <header>
                  <h3>Ranking (ranking.json)</h3>
                </header>
                <dl className="def">
                  <dt>score</dt>
                  <dd>{sig(ranking.score)}</dd>
                  <dt>pooledRank</dt>
                  <dd>{ranking.pooledRank}</dd>
                  <dt>withinClientRank</dt>
                  <dd>{ranking.withinClientRank}</dd>
                </dl>
              </section>
            )}
          </div>
        </div>

        {bundle.methods === null && <p className="dt-note">Call sites not loaded: methods.jsonl was not provided.</p>}

        {callSites.length > 0 && (
          <section className="panel">
            <header>
              <div>
                <h3>Method-level call sites</h3>
                <p>{`Where ${classOf(pair.client)} calls ${classOf(pair.server)}, grouped by caller.`}</p>
              </div>
            </header>
            <MethodCallTable rows={callSites} />
          </section>
        )}
        </>
      )}
      </div>
    </div>
  );
}
