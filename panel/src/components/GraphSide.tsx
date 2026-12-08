import { Link } from "react-router-dom";
import { useRunLink } from "../context/RunContext.js";
import { FLAG_LABEL, pairPath } from "../lib/overviewModel.js";
import { classOf, packageOf } from "../lib/aggregations.js";
import { fmt3 } from "../lib/classProfile.js";
import type { IdcRow, SgcProfile, VolatilityRow } from "../types/contract.gen.js";
import { formatAt, fqnOf } from "../lib/graphDrill.js";
import type { ContainerView, DrillLink, DrillScope, EgoView, PairDetail } from "../lib/graphDrill.js";
import { KIND_LABEL, graphSearch, shortMethod } from "../lib/graphLinks.js";

const icp = (v: number): string => (Number.isInteger(v) ? String(v) : v.toFixed(2));
const nameOf = (scope: DrillScope, id: string): string => (scope.known.has(id) ? classOf(id) : id);

export interface ContainerSideProps {
  scope: DrillScope;
  view: ContainerView;
  /** Name of the viewed package (or the root) for the heading. */
  title: string;
  selected: DrillLink | null;
  onSelect: (linkId: string | null) => void;
}

/** Container side panel: the selected link's class pairs, or a summary of the package. */
export function ContainerSide({ scope, view, title, selected, onSelect }: ContainerSideProps) {
  if (selected) {
    return (
      <>
        <h3 className="mono gh">
          {nameOf(scope, selected.a)} <span aria-hidden="true">→</span> {nameOf(scope, selected.b)}
        </h3>
        <p className="sub">
          {selected.pairs.length} class {selected.pairs.length === 1 ? "pair" : "pairs"} make up this link. Open one to see
          its method calls.
        </p>
        <ul className="members">
          {selected.pairs.map((p) => (
            <li key={`${p.client}>${p.server}`}>
              <Link className="mono" to={{ search: graphSearch(formatAt({ kind: "pair", client: p.client, server: p.server })) }}>
                {classOf(p.client)} <span aria-hidden="true">→</span> {classOf(p.server)}
                <span className="sr-only"> (open pair)</span>
              </Link>
              <span className="num">{icp(p.icp)}</span>
            </li>
          ))}
        </ul>
        <div className="gfoot">
          <button type="button" className="btn" onClick={() => onSelect(null)}>
            Clear selection
          </button>
        </div>
      </>
    );
  }

  const st = view.stats;
  const top = view.links.slice(0, 5);
  const hot = view.nodes.filter((n) => n.flags.length > 0 || n.hotspotClasses > 0);
  return (
    <>
      <h3 className="mono gh">{title}</h3>
      <p className="sub">
        {view.pkg === "" ? `${st.classes} classes` : <span className="mono xs">{fqnOf(scope, view.pkg)}</span>}
      </p>
      <dl className="def">
        <dt>Classes</dt>
        <dd>{st.classes}</dd>
        <dt>Class pairs inside</dt>
        <dd>{st.inside}</dd>
        <dt>Pairs going out</dt>
        <dd>{st.out}</dd>
        <dt>Pairs coming in</dt>
        <dd>{st.inn}</dd>
        <dt>Kept inside</dt>
        <dd>{Math.round(st.kept * 100)}%</dd>
      </dl>
      {top.length > 0 && (
        <>
          <h4 className="gsec">Strongest links</h4>
          <ul className="members">
            {top.map((l) => (
              <li key={l.id}>
                <button type="button" className="gpick" onClick={() => onSelect(l.id)}>
                  <span className="mono">
                    {nameOf(scope, l.a)} <span aria-hidden="true">→</span> {nameOf(scope, l.b)}
                  </span>
                </button>
                <span className="num">{l.weightKind === "icp" ? `ICP ${icp(l.weight)}` : `${l.weight} pairs`}</span>
              </li>
            ))}
          </ul>
        </>
      )}
      {hot.length > 0 && (
        <>
          <h4 className="gsec">Hotspots</h4>
          <ul className="members">
            {hot.map((n) => (
              <li key={n.id}>
                <Link className="mono" to={{ search: graphSearch(n.at) }}>
                  {n.label}
                </Link>
                {n.flags.map((f) => (
                  <span key={f} className="tag high">
                    {FLAG_LABEL[f]}
                  </span>
                ))}
                {n.kind === "package" && n.hotspotClasses > 0 && (
                  <span className="muted xs">{n.hotspotClasses} hotspot classes inside</span>
                )}
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}

export interface ClassSideProps {
  scope: DrillScope;
  ego: EgoView;
  /** The focused class's audit rows; a missing part prints a dash. */
  profile?: { idc?: IdcRow | undefined; sgc?: SgcProfile | undefined; volatility?: VolatilityRow | undefined };
}

/** Class side panel: flags as words, the strongest partners, and the class detail link. */
export function ClassSide({ scope, ego, profile }: ClassSideProps) {
  const link = useRunLink();
  const fqn = fqnOf(scope, ego.id);
  const partners = [
    ...ego.clients.map((e) => ({ e, from: e.id, to: ego.id })),
    ...ego.servers.map((e) => ({ e, from: ego.id, to: e.id })),
  ].sort((p, q) => q.e.link.icp - p.e.link.icp);
  const usesCount = ego.servers.length + ego.serversHidden;
  const usedByCount = ego.clients.length + ego.clientsHidden;
  const strongest = partners[0];
  const hidden = ego.clientsHidden + ego.serversHidden;

  return (
    <>
      <h3 className="mono gh">{ego.label}</h3>
      <p className="sub">
        <span className="mono xs">{fqn}</span>
      </p>
      <div className="gflags">
        {ego.flags.length === 0 ? (
          <span className="muted xs">No hotspot flags</span>
        ) : (
          ego.flags.map((f) => (
            <span key={f} className="tag high">
              {FLAG_LABEL[f]}
            </span>
          ))
        )}
      </div>
      <dl className="def">
        <dt>Uses</dt>
        <dd>{usesCount}</dd>
        <dt>Used by</dt>
        <dd>{usedByCount}</dd>
        <dt>Strongest ICP</dt>
        <dd>{strongest ? icp(strongest.e.link.icp) : "none"}</dd>
        <dt>IDC</dt>
        <dd>{fmt3(profile?.idc?.idc)}</dd>
        <dt>IDC net</dt>
        <dd>{fmt3(profile?.idc?.idcNet)}</dd>
        <dt>SGC max grade</dt>
        <dd>{profile?.sgc?.maxGradeLetter ?? "—"}</dd>
        <dt>V-hat</dt>
        <dd>{fmt3(profile?.volatility?.vHat)}</dd>
      </dl>
      {partners.length > 0 && (
        <>
          <h4 className="gsec">Pairs by ICP</h4>
          <ul className="members">
            {partners.slice(0, 6).map(({ e, from, to }) => (
              <li key={`${from}>${to}`}>
                <Link className="mono" to={{ search: graphSearch(e.pairAt) }}>
                  {classOf(from)} <span aria-hidden="true">→</span> {classOf(to)}
                </Link>
                <span className="num">{icp(e.link.icp)}</span>
              </li>
            ))}
          </ul>
        </>
      )}
      {hidden > 0 && <p className="sub">{hidden} more not shown. Lower the cap by raising the minimum ICP.</p>}
      <div className="gfoot">
        <Link className="btn" to={link(`/packages/${encodeURIComponent(packageOf(fqn))}/classes/${encodeURIComponent(fqn)}`)}>
          Open class detail
        </Link>
        {strongest && (
          <Link className="btn primary" to={{ search: graphSearch(strongest.e.pairAt) }}>
            Show strongest pair
          </Link>
        )}
      </div>
    </>
  );
}

export interface PairSideProps {
  scope: DrillScope;
  client: string;
  server: string;
  detail: PairDetail;
}

/** Pair side panel: the method call list, or an honest note when method data is missing. */
export function PairSide({ scope, client, server, detail }: PairSideProps) {
  const link = useRunLink();
  const clientFqn = fqnOf(scope, client);
  const serverFqn = fqnOf(scope, server);
  const edge = detail.edge;
  return (
    <>
      <h3 className="mono gh">
        {classOf(client)} <span aria-hidden="true">→</span> {classOf(server)}
      </h3>
      <p className="sub">
        {edge ? edge.dependencyKinds.map((k) => KIND_LABEL[k] ?? k).join(", ") : "No edge for this pair in the graph"}
      </p>
      {edge && (
        <dl className="def">
          <dt>ICP</dt>
          <dd>{icp(edge.icp)}</dd>
          <dt>CA</dt>
          <dd>{edge.ca}</dd>
          <dt>CM</dt>
          <dd>{edge.cm}</dd>
          {detail.status === "loaded" && (
            <>
              <dt>Call sites</dt>
              <dd>{detail.callSites}</dd>
              <dt>Calling methods</dt>
              <dd>{detail.groups.length}</dd>
            </>
          )}
        </dl>
      )}
      <h4 className="gsec">Method calls</h4>
      {detail.status === "not-loaded" ? (
        <p className="gempty">Method-level data was not loaded in this bundle (methods.jsonl was not provided).</p>
      ) : detail.groups.length === 0 ? (
        <p className="gempty">No method call sites were recorded for this pair.</p>
      ) : (
        <ul className="members">
          {detail.groups.map((g) => (
            <li key={g.caller}>
              <span className="mono">{g.label}</span>
              <span className="mono xs" title={g.callees.join(", ")}>calls {g.callees.map((c) => shortMethod(c, 60)).join(", ")}</span>
            </li>
          ))}
        </ul>
      )}
      <div className="gfoot">
        <Link className="btn primary" to={link(pairPath(clientFqn, serverFqn))}>
          Open pair detail
        </Link>
        <Link className="btn" to={{ search: graphSearch(formatAt({ kind: "class", id: server })) }}>
          Go to {classOf(server)}
        </Link>
      </div>
    </>
  );
}

export type LegendKind = "container" | "class" | "pair";

const SWATCH = { width: 30, height: 12 } as const;

/** Legend row under the canvas, for the view that is shown. */
export function GraphLegend({ kind }: { kind: LegendKind }) {
  if (kind === "container") {
    return (
      <div className="glegend">
        <span>
          <svg {...SWATCH} aria-hidden="true">
            <path d="M2 6h26" stroke="var(--accent)" strokeWidth={4} strokeOpacity={0.8} />
          </svg>
          Line weight: class pairs between packages, ICP between two classes
        </span>
        <span>
          <svg {...SWATCH} aria-hidden="true">
            <path d="M2 6h26" stroke="var(--high)" strokeWidth={2} strokeDasharray="7 4" />
          </svg>
          Dashed red: part of a package cycle
        </span>
        <span>
          <svg width="16" height="16" aria-hidden="true">
            <circle cx="8" cy="8" r="6" fill="none" stroke="var(--line)" strokeWidth={3} />
            <circle cx="8" cy="8" r="6" fill="none" stroke="var(--accent)" strokeWidth={3} strokeDasharray="26 40" transform="rotate(-90 8 8)" />
          </svg>
          Ring: share of class pairs that stay inside
        </span>
        <span>
          <svg width="12" height="12" aria-hidden="true">
            <circle cx="6" cy="6" r="3" fill="var(--high)" />
          </svg>
          Hotspot class
        </span>
        <span>
          <svg width="16" height="16" aria-hidden="true">
            <circle cx="8" cy="8" r="6" fill="var(--sunken)" stroke="var(--line-2)" strokeDasharray="3 3" />
          </svg>
          Outside this package
        </span>
      </div>
    );
  }
  if (kind === "class") {
    return (
      <div className="glegend">
        <span>
          <svg {...SWATCH} aria-hidden="true">
            <path d="M2 6h26" stroke="var(--accent)" strokeWidth={4} strokeOpacity={0.8} />
          </svg>
          Line weight and number: ICP
        </span>
        <span>
          <svg {...SWATCH} aria-hidden="true">
            <path d="M2 6h26" stroke="var(--high)" strokeWidth={2} strokeDasharray="7 4" />
          </svg>
          Dashed red: crosses a package cycle
        </span>
        <span>
          <svg width="16" height="16" aria-hidden="true">
            <circle cx="8" cy="8" r="6" fill="var(--high-bg)" stroke="var(--high)" strokeWidth={2} />
          </svg>
          Hotspot class
        </span>
        <span>Select a line to open its pair</span>
      </div>
    );
  }
  return (
    <div className="glegend">
      <span>
        <svg {...SWATCH} aria-hidden="true">
          <path d="M2 6h26" stroke="var(--accent)" strokeWidth={1.6} strokeOpacity={0.6} />
        </svg>
        One call from a calling method to a called method
      </span>
    </div>
  );
}
