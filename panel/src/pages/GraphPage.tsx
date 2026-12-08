import { Fragment, useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { FormEvent } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { useData } from "../context/DataContext.js";
import { ClassCanvas, ContainerCanvas, PairCanvas } from "../components/GraphCanvas.js";
import type { ZoomState } from "../components/GraphCanvas.js";
import { ClassSide, ContainerSide, GraphLegend, PairSide } from "../components/GraphSide.js";
import { classProfile } from "../lib/classProfile.js";
import { graphSearch } from "../lib/graphLinks.js";
import type { LegendKind } from "../components/GraphSide.js";
import {
  buildScope,
  containerView,
  crumbsOf,
  depthOf,
  egoView,
  findClasses,
  formatAt,
  fqnOf,
  pairDetail,
  parseAt,
  ROOT_LEVEL,
  upOf,
} from "../lib/graphDrill.js";
import type { DrillLevel, DrillScope, ViewFilters } from "../lib/graphDrill.js";
import type { Pt } from "../lib/graphGeometry.js";
import "./hotspots.css";
import "./graph.css";

/**
 * Reads the `at` param. Links from other pages carry absolute class names (for example the pair detail's graph
 * link); the graph addresses root-relative ids, so an absolute form is rewritten before parsing.
 */
function resolveLevel(scope: DrillScope, raw: string | null): DrillLevel {
  const direct = parseAt(scope, raw);
  if (direct.kind !== "root" || raw === null || scope.root === "") return direct;
  const root = scope.root;
  const strip = (id: string): string | null => (id === root ? "" : id.startsWith(`${root}.`) ? id.slice(root.length + 1) : null);
  if (raw.startsWith("p:") || raw.startsWith("c:")) {
    const id = strip(raw.slice(2));
    return id === null ? direct : parseAt(scope, `${raw.slice(0, 2)}${id}`);
  }
  if (raw.startsWith("e:")) {
    const body = raw.slice(2);
    const cut = body.indexOf(">");
    if (cut < 0) return direct;
    const client = strip(body.slice(0, cut));
    const server = strip(body.slice(cut + 1));
    return client === null || server === null ? direct : parseAt(scope, `e:${client}>${server}`);
  }
  return direct;
}

/** Packages whose full name equals the query, or the classes that match it. */
function findTarget(scope: DrillScope, query: string): DrillLevel | null {
  const q = query.trim();
  if (q === "") return null;
  for (const p of scope.packages) if (fqnOf(scope, p) === q) return parseAt(scope, `p:${p}`);
  if (q === scope.root) return ROOT_LEVEL;
  const hit = findClasses(scope, q).find((h) => h.fqn === q) ?? findClasses(scope, q)[0];
  return hit ? parseAt(scope, hit.at) : null;
}

export function GraphPage() {
  const bundle = useData();
  const [params, setParams] = useSearchParams();
  const scope = useMemo(() => (bundle ? buildScope(bundle) : null), [bundle]);
  const rawAt = params.get("at");
  const level = useMemo(() => (scope ? resolveLevel(scope, rawAt) : ROOT_LEVEL), [scope, rawAt]);
  const at = scope ? formatAt(level) : "";

  const [minIcp, setMinIcp] = useState(0);
  // ICP is a whole count; the slider runs from 0 to the largest ICP of a used edge.
  const maxIcp = useMemo(
    () => (scope ? scope.edges.reduce((m, e) => (e.uses && e.icp > m ? e.icp : m), 1) : 1),
    [scope],
  );
  const [showCycles, setShowCycles] = useState(true);
  const [includeIsolated, setIncludeIsolated] = useState(true);
  const [selection, setSelection] = useState<{ at: string; id: string } | null>(null);
  const [hover, setHover] = useState<{ at: string; id: string } | null>(null);
  const [zoomState, setZoom] = useState<(ZoomState & { at: string }) | null>(null);
  const [query, setQuery] = useState("");

  const containerLevel = level.kind === "root" || level.kind === "package";
  const pkg = level.kind === "package" ? level.pkg : "";

  const view = useMemo(
    () =>
      scope && containerLevel
        ? containerView(scope, pkg, { minIcp, showCycles, includeIsolated } satisfies ViewFilters)
        : null,
    [scope, containerLevel, pkg, minIcp, showCycles, includeIsolated],
  );
  const ego = useMemo(
    () =>
      scope && level.kind === "class"
        ? egoView(scope, level.id, { minIcp, showCycles, includeIsolated: true })
        : null,
    [scope, level, minIcp, showCycles],
  );
  const pair = useMemo(
    () => (scope && level.kind === "pair" ? pairDetail(scope, level.client, level.server) : null),
    [scope, level],
  );

  const go = useCallback(
    (next: DrillLevel, origin: Pt | null) => {
      if (!scope) return;
      const nextAt = formatAt(next);
      const dir = depthOf(scope, next) > depthOf(scope, level) ? "z-in" : "z-out";
      setZoom({ at: nextAt, dir, origin });
      setParams(nextAt === "" ? {} : { at: nextAt });
    },
    [scope, level, setParams],
  );

  useEffect(() => {
    if (!scope) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== "Escape" || level.kind === "root") return;
      const t = e.target;
      if (t instanceof HTMLElement && /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName)) return;
      go(upOf(scope, level), null);
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [scope, level, go]);

  // A drill step remounts the canvas and drops keyboard focus to the body; move it to the new canvas.
  const canvasRef = useRef<HTMLDivElement>(null);
  const prevAt = useRef(at);
  useEffect(() => {
    if (prevAt.current === at) return;
    prevAt.current = at;
    const wrap = canvasRef.current;
    const active = document.activeElement;
    // The old canvas is detached on remount; focus is still "lost" when it sits on the body, nothing, or the detached node.
    if (wrap && (!active || active === document.body || !active.isConnected || wrap.contains(active))) {
      wrap.querySelector("svg")?.focus({ preventScroll: true });
    }
  }, [at]);

  const hits = useMemo(() => (scope ? findClasses(scope, query) : []), [scope, query]);

  if (!bundle || !scope) return null;

  const selectedId = selection?.at === at ? selection.id : null;
  const hoverId = hover?.at === at ? hover.id : null;
  const zoom = zoomState && zoomState.at === at ? zoomState : null;
  const crumbs = crumbsOf(scope, level);
  const onOpen = (target: string, origin: Pt) => go(parseAt(scope, target), origin);
  const onSelect = (id: string | null) => setSelection(id ? { at, id } : null);
  const onHover = (id: string | null) => setHover(id ? { at, id } : null);

  const submitFind = (e: FormEvent) => {
    e.preventDefault();
    const target = findTarget(scope, query);
    if (target) go(target, null);
  };

  const heading = (
    <div className="pagehead">
      <div>
        <h1>Graph</h1>
        <p>
          Start at the top-level packages and click to go deeper: package, subpackage, class, then the method calls behind
          one pair. Esc goes up a level.
        </p>
      </div>
    </div>
  );

  if (bundle.graph.length === 0) {
    return (
      <div>
        {heading}
        <p className="gempty">No graph edges in this bundle.</p>
      </div>
    );
  }

  const toolbar = (
    <form className="toolbar gtools" role="search" onSubmit={submitFind}>
      <label className="gl" htmlFor="graph-find">
        Find
      </label>
      <div className="field gfind">
        <input
          id="graph-find"
          type="search"
          list="graph-find-list"
          placeholder="Class or package"
          autoComplete="off"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
      </div>
      <datalist id="graph-find-list">
        {hits.map((h) => (
          <option key={h.id} value={h.fqn} />
        ))}
      </datalist>
      <button type="submit" className="btn">
        Go
      </button>
      <label className="gmin">
        <span>
          Min ICP <output>{minIcp}</output>
        </span>
        <input
          type="range"
          min={0}
          max={maxIcp}
          step={1}
          value={minIcp}
          aria-label="Minimum ICP"
          onChange={(e) => setMinIcp(Number(e.target.value))}
        />
      </label>
      <label className="gcheck">
        <input type="checkbox" checked={showCycles} onChange={(e) => setShowCycles(e.target.checked)} /> Highlight cycles
      </label>
      <label className="gcheck">
        <input type="checkbox" checked={includeIsolated} onChange={(e) => setIncludeIsolated(e.target.checked)} /> Show
        classes with no links
      </label>
      {query.trim() !== "" && hits.length === 0 && (
        <span className="muted xs" role="status">
          No class matches.
        </span>
      )}
    </form>
  );

  let canvas;
  let side;
  let count = "";
  let legend: LegendKind = "container";
  if (view) {
    const hidden = view.hiddenLinks;
    count =
      hidden > 0
        ? `${view.links.length} of ${view.totalLinks} links shown. ${hidden} more links not shown, raise the minimum`
        : `${view.totalLinks} ${view.totalLinks === 1 ? "link" : "links"}`;
    const selected = selectedId === null ? null : view.links.find((l) => l.id === selectedId) ?? null;
    canvas = (
      <ContainerCanvas
        key={at}
        scope={scope}
        view={view}
        title={crumbs[crumbs.length - 1]!.label}
        selectedId={selected?.id ?? null}
        hoverId={hoverId}
        zoom={zoom}
        onSelect={onSelect}
        onOpen={onOpen}
        onHover={onHover}
      />
    );
    side = (
      <ContainerSide
        scope={scope}
        view={view}
        title={crumbs[crumbs.length - 1]!.label}
        selected={selected}
        onSelect={onSelect}
      />
    );
  } else if (ego) {
    count = `Uses ${ego.servers.length + ego.serversHidden}, used by ${ego.clients.length + ego.clientsHidden}`;
    const hiddenCount = ego.clientsHidden + ego.serversHidden;
    if (hiddenCount > 0) count += `. ${hiddenCount} more not shown`;
    canvas = <ClassCanvas key={at} ego={ego} hoverId={hoverId} zoom={zoom} onOpen={onOpen} onHover={onHover} />;
    side = <ClassSide scope={scope} ego={ego} profile={classProfile(bundle.audit, fqnOf(scope, ego.id))} />;
    legend = "class";
  } else if (pair && level.kind === "pair") {
    count =
      pair.status === "loaded"
        ? `${pair.callSites} call ${pair.callSites === 1 ? "site" : "sites"}`
        : "Method data not loaded";
    canvas = (
      <PairCanvas key={at} client={level.client} server={level.server} detail={pair} zoom={zoom} />
    );
    side = <PairSide scope={scope} client={level.client} server={level.server} detail={pair} />;
    legend = "pair";
  }

  return (
    <div>
      {heading}
      <div className="gwrap">
        <section className="panel gpanel">
          {toolbar}
          <header>
            <nav className="crumbs gcrumbs" aria-label="Graph level">
              {crumbs.map((c, i) =>
                i === crumbs.length - 1 ? (
                  <span key={`${c.at}-${i}`} className="here" aria-current="page">
                    {c.label}
                  </span>
                ) : (
                  <Fragment key={`${c.at}-${i}`}>
                    <Link to={{ search: graphSearch(c.at) }} className={i > 0 ? "mono" : undefined}>
                      {c.label}
                    </Link>
                    <span className="gsep" aria-hidden="true">
                      ›
                    </span>
                  </Fragment>
                ),
              )}
            </nav>
            <span className="muted xs" role="status">
              {count}
            </span>
          </header>
          <div className="gcanvas" ref={canvasRef}>
            {canvas}
          </div>
          <GraphLegend kind={legend} />
        </section>
        <aside className="panel detail gside" aria-live="polite">
          {side}
        </aside>
      </div>
    </div>
  );
}
