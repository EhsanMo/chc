import { useLayoutEffect, useRef, useState } from "react";
import type { CSSProperties, KeyboardEvent, ReactNode } from "react";
import { classOf, packageOf } from "../lib/aggregations.js";
import { classesIn } from "../lib/graphDrill.js";
import type { ContainerView, DrillLink, DrillNode, DrillScope, EgoView, PairDetail } from "../lib/graphDrill.js";
import {
  GRAPH_CENTER,
  GRAPH_HEIGHT,
  GRAPH_WIDTH,
  arcDash,
  classDots,
  classRadius,
  fitViewBox,
  linkCurve,
  linkOpacity,
  linkWidth,
  outwardLabel,
  packageRadius,
  arcRing,
  SATELLITE_GAP,
  satelliteRadius,
  satelliteSeparation,
  spreadAngles,
} from "../lib/graphGeometry.js";
import type { LabelSpot, Pt } from "../lib/graphGeometry.js";
import { KIND_LABEL, shortMethod } from "../lib/graphLinks.js";

/** Opens a graph level. `at` is the level's address; `origin` is where the click happened, for the zoom. */
export type OpenHandler = (at: string, origin: Pt) => void;
export type HoverHandler = (id: string | null) => void;

/** Zoom state for the stage group: going deeper zooms in, going up zooms out. Only set after a click or key. */
export interface ZoomState {
  dir: "z-in" | "z-out";
  origin: Pt | null;
}

const C = GRAPH_CENTER;
const pct = (v: number): string => `${Math.round(v * 100)}%`;
const icpText = (v: number): string => (Number.isInteger(v) ? String(v) : v.toFixed(2));
const plural = (n: number, word: string): string =>
  `${n} ${n === 1 ? word : word === "class" ? "classes" : `${word}s`}`;

/** Activates on Enter or Space, the keys a button or link answers to. */
function activateOn(run: () => void) {
  return (e: KeyboardEvent) => {
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      run();
    }
  };
}

function hoverProps(id: string, onHover: HoverHandler) {
  return {
    onMouseEnter: () => onHover(id),
    onMouseLeave: () => onHover(null),
    onFocus: () => onHover(id),
    onBlur: () => onHover(null),
  };
}

/**
 * Fits the viewBox to the drawn content (getBBox of the stage) after each render of new content. Where getBBox is
 * unavailable (jsdom), the fixed fallback box is used.
 */
function useFittedBox(stageKey: unknown, fallback: string) {
  const ref = useRef<SVGSVGElement>(null);
  const [box, setBox] = useState(fallback);
  useLayoutEffect(() => {
    const stage = ref.current?.querySelector<SVGGraphicsElement>(".stage");
    if (stage && typeof stage.getBBox === "function") {
      const b = stage.getBBox();
      setBox(fitViewBox(b));
    } else {
      setBox(fallback);
    }
  }, [stageKey, fallback]);
  return { ref, box };
}

function stageClass(zoom: ZoomState | null): string {
  return zoom ? `stage ${zoom.dir}` : "stage";
}

/** A label block (one or two lines) placed outward from the ring centre. */
function NodeLabel({ spot, first, second, cls, hidden }: { spot: LabelSpot; first: string; second?: ReactNode; cls: string; hidden: boolean }) {
  return (
    <g className={hidden ? "hl" : undefined}>
      <text className={cls} x={spot.x} y={spot.y} textAnchor={spot.anchor} dominantBaseline={spot.baseline}>
        {first}
      </text>
      {second !== undefined && (
        <text className="lbl2" x={spot.x} y={spot.y + spot.step} textAnchor={spot.anchor} dominantBaseline={spot.baseline}>
          {second}
        </text>
      )}
    </g>
  );
}

interface ContainerLayout {
  pos: Map<string, Pt>;
  radius: Map<string, number>;
  /** Radius of the ring a link leaves from (node radius, plus the accent arc for packages). */
  ring: Map<string, number>;
  frame: number;
  fallback: string;
}

/** Radial layout: inner nodes on a ring, satellites on an outer ring toward the nodes they link to. */
function layoutContainer(view: ContainerView): ContainerLayout {
  const inner = view.nodes.filter((n) => n.kind !== "satellite");
  const sats = view.nodes.filter((n) => n.kind === "satellite");
  const pos = new Map<string, Pt>();
  const radius = new Map<string, number>();
  const ring = new Map<string, number>();
  const byId = new Map<string, DrillNode>(view.nodes.map((n) => [n.id, n]));

  const radii = inner.map((n) => (n.kind === "class" ? classRadius(n.degree) : packageRadius(n.classCount)));
  const { points, radius: ringR } = arcRing(radii, 26, C, 90);
  points.forEach((p, i) => {
    const n = inner[i]!;
    pos.set(n.id, p);
    radius.set(n.id, radii[i]!);
    ring.set(n.id, n.kind === "class" ? radii[i]! : radii[i]! + 6);
  });
  const frame = inner.length <= 1 ? 140 : ringR + Math.max(...radii) + 36;
  const satelliteRing = frame + SATELLITE_GAP;

  const prefs = sats.map((s) => {
    let sx = 0;
    let sy = 0;
    for (const l of view.links) {
      const other = l.a === s.id ? l.b : l.b === s.id ? l.a : null;
      const q = other === null ? undefined : pos.get(other);
      if (q) {
        sx += q.x - C.x;
        sy += q.y - C.y;
      }
    }
    return { id: s.id, angle: Math.atan2(sy, sx || 1e-3) };
  });
  for (const s of spreadAngles(prefs, satelliteSeparation(sats.length))) {
    const node = byId.get(s.id)!;
    pos.set(s.id, { x: C.x + satelliteRing * Math.cos(s.angle), y: C.y + satelliteRing * Math.sin(s.angle) });
    const r = satelliteRadius(node.at.startsWith("c:"));
    radius.set(s.id, r);
    ring.set(s.id, r);
  }

  return { pos, radius, ring, frame, fallback: `0 0 ${GRAPH_WIDTH} ${GRAPH_HEIGHT}` };
}

export interface ContainerCanvasProps {
  scope: DrillScope;
  view: ContainerView;
  /** The viewed package's name, drawn inside the frame. */
  title: string;
  selectedId: string | null;
  hoverId: string | null;
  zoom: ZoomState | null;
  onSelect: (linkId: string | null) => void;
  onOpen: OpenHandler;
  onHover: HoverHandler;
}

export function ContainerCanvas(props: ContainerCanvasProps) {
  const { scope, view, title, selectedId, hoverId, zoom, onSelect, onOpen, onHover } = props;
  const lay = layoutContainer(view);
  const { ref, box } = useFittedBox(view, lay.fallback);
  const labelOf = new Map(view.nodes.map((n) => [n.id, n.label]));
  const short = (id: string): string => labelOf.get(id) ?? classOf(id);
  const dense = view.nodes.filter((n) => n.kind !== "satellite").length > 14;
  const neighbours = new Set<string>();
  const linkOn = (l: DrillLink): boolean => hoverId !== null && (l.a === hoverId || l.b === hoverId);
  if (hoverId !== null) {
    neighbours.add(hoverId);
    for (const l of view.links) {
      if (l.a === hoverId || l.b === hoverId) {
        neighbours.add(l.a);
        neighbours.add(l.b);
      }
    }
  }
  const hovering = hoverId !== null;
  const isNeighbour = (id: string): boolean => neighbours.has(id);

  const linkEls = view.links.map((l) => {
    const p = lay.pos.get(l.a)!;
    const q = lay.pos.get(l.b)!;
    const curve = linkCurve(p, q, {
      pull: l.satelliteEnd ? 0 : 0.28,
      bend: 14,
      center: C,
      fromRadius: lay.ring.get(l.a)!,
      toRadius: lay.ring.get(l.b)! + 3,
    });
    const isSel = selectedId === l.id;
    const on = linkOn(l);
    const label = l.at
      ? `${short(l.a)} uses ${short(l.b)}: ICP ${icpText(l.weight)}. Press Enter to open the pair.`
      : `${short(l.a)} uses ${short(l.b)}: ${plural(l.weight, "class pair")}. Press Enter to ${isSel ? "clear" : "list"} the pairs.`;
    const open = () => (l.at ? onOpen(l.at, curve.mid) : onSelect(isSel ? null : l.id));
    const hot = l.cycle;
    const cls = ["lk", isSel && "sel", on && "on"].filter(Boolean).join(" ");
    return (
      <g
        key={l.id}
        className={cls}
        role="button"
        tabIndex={0}
        aria-label={label}
        aria-pressed={l.at ? undefined : isSel}
        onClick={open}
        onKeyDown={activateOn(open)}
      >
        <path
          className="ln"
          d={curve.d}
          fill="none"
          stroke={hot ? "var(--high)" : "var(--accent)"}
          strokeOpacity={linkOpacity(l.strength)}
          strokeWidth={linkWidth(l.strength)}
          strokeDasharray={hot ? "7 4" : undefined}
          markerEnd={hot ? "url(#graph-arrow-hot)" : "url(#graph-arrow)"}
        />
        <path d={curve.d} fill="none" stroke="transparent" strokeWidth={14} />
        {l.at && (
          <text className="ev" x={curve.nearEnd.x} y={curve.nearEnd.y - 6} textAnchor="middle">
            {icpText(l.weight)}
          </text>
        )}
        <title>{label}</title>
      </g>
    );
  });

  const nodeEls = view.nodes.map((n) => {
    const p = lay.pos.get(n.id)!;
    const r = lay.radius.get(n.id)!;
    const on = isNeighbour(n.id) && hovering;
    const wrap = (cls: string, aria: string, open: () => void, body: ReactNode) => (
      <g
        key={n.id}
        className={`gn ${cls}${on ? " on" : ""}`}
        role="button"
        tabIndex={0}
        aria-label={aria}
        onClick={open}
        onKeyDown={activateOn(open)}
        {...hoverProps(n.id, onHover)}
      >
        {body}
      </g>
    );

    if (n.kind === "satellite") {
      const isClass = n.at.startsWith("c:");
      const spot = outwardLabel(C, p, r + 8);
      return wrap(
        "sat",
        `Go to ${isClass ? "class" : "package"} ${n.id}, outside this package`,
        () => onOpen(n.at, p),
        <>
          <circle className="fr" cx={p.x} cy={p.y} r={r + 6} />
          <circle cx={p.x} cy={p.y} r={r} fill="var(--sunken)" stroke="var(--line-2)" strokeDasharray="3 3" />
          <text className={`${isClass ? "lblm" : "lbl"} satl`} x={spot.x} y={spot.y} textAnchor={spot.anchor} dominantBaseline={spot.baseline}>
            {n.label}
          </text>
        </>,
      );
    }

    if (n.kind === "class") {
      const flagged = n.flags.length > 0;
      const spot = outwardLabel(C, p, r + 17);
      return wrap(
        "",
        `Class ${n.label}${flagged ? `, hotspot (${n.flags.join(", ").toLowerCase().replace(/_/g, " ")})` : ""}. Enter opens its couplings`,
        () => onOpen(n.at, p),
        <>
          <circle className="fr" cx={p.x} cy={p.y} r={r + 6} />
          <circle
            cx={p.x}
            cy={p.y}
            r={r}
            fill={flagged ? "var(--high-bg)" : "var(--surface)"}
            stroke={flagged ? "var(--high)" : "var(--ink-2)"}
            strokeWidth={flagged ? 2 : 1.3}
          />
          <circle cx={p.x} cy={p.y} r={2.6} fill={flagged ? "var(--high)" : "var(--ink-2)"} />
          <NodeLabel spot={spot} first={n.label} cls="lblm" hidden={dense} />
        </>,
      );
    }

    // Package node: circle with inner dots for its classes, an accent arc for the inside share.
    const members = classesIn(scope, n.id);
    const spot = outwardLabel(C, p, r + 18);
    const arcR = r + 4.5;
    const dots = classDots(members.length, r, p);
    return wrap(
      "",
      `Drill into package ${n.id}, ${plural(n.classCount, "class")}, ${pct(n.insideShare ?? 0)} of its class pairs stay inside${n.inCycle ? ", in a package cycle" : ""}`,
      () => onOpen(n.at, p),
      <>
        <circle className="fr" cx={p.x} cy={p.y} r={r + 9} />
        <circle cx={p.x} cy={p.y} r={arcR} fill="none" stroke="var(--line)" strokeWidth={3} />
        <circle
          cx={p.x}
          cy={p.y}
          r={arcR}
          fill="none"
          stroke="var(--accent)"
          strokeWidth={3}
          strokeDasharray={arcDash(arcR, n.insideShare ?? 0)}
          transform={`rotate(-90 ${p.x} ${p.y})`}
        />
        <circle cx={p.x} cy={p.y} r={r} fill="var(--surface)" stroke="var(--line-2)" />
        {members.map((c, i) => {
          const hot = (scope.flags.get(c)?.length ?? 0) > 0;
          const d = dots[i]!;
          return (
            <circle key={c} cx={d.x} cy={d.y} r={hot ? 2.8 : 2.1} fill={hot ? "var(--high)" : "var(--ink-2)"} fillOpacity={hot ? 1 : 0.5} />
          );
        })}
        <NodeLabel
          spot={spot}
          first={n.label}
          cls="lbl"
          hidden={dense && r < 30}
          second={
            <>
              {plural(n.classCount, "class")}
              {n.inCycle && <tspan fill="var(--high)">, in a cycle</tspan>}
            </>
          }
        />
      </>,
    );
  });

  const empty = view.nodes.length === 0;
  return (
    <svg
      ref={ref}
      viewBox={box}
      role="group"
      aria-label={`Coupling inside ${title}`}
      tabIndex={-1}
      className={hovering ? "hov" : undefined}
    >
      <Defs />
      <g className={stageClass(zoom)} style={zoomStyle(zoom)}>
        <circle cx={C.x} cy={C.y} r={lay.frame} fill="var(--sunken)" stroke="var(--line-2)" />
        <text className="lbl2" x={C.x} y={C.y - lay.frame - 8} textAnchor="middle">
          {title}
        </text>
        {linkEls}
        {nodeEls}
        {empty && (
          <text className="lbl2" x={C.x} y={C.y} textAnchor="middle">
            No classes match the filters.
          </text>
        )}
      </g>
    </svg>
  );
}

function zoomStyle(zoom: ZoomState | null): CSSProperties | undefined {
  return zoom?.origin ? { transformOrigin: `${zoom.origin.x}px ${zoom.origin.y}px` } : undefined;
}

function Defs() {
  return (
    <defs>
      <marker id="graph-arrow" viewBox="0 0 10 10" refX="8" refY="5" markerUnits="userSpaceOnUse" markerWidth="9" markerHeight="9" orient="auto">
        <path d="M0 1 L9 5 L0 9z" fill="var(--accent)" />
      </marker>
      <marker id="graph-arrow-hot" viewBox="0 0 10 10" refX="8" refY="5" markerUnits="userSpaceOnUse" markerWidth="9" markerHeight="9" orient="auto">
        <path d="M0 1 L9 5 L0 9z" fill="var(--high)" />
      </marker>
    </defs>
  );
}

export interface ClassCanvasProps {
  ego: EgoView;
  hoverId: string | null;
  zoom: ZoomState | null;
  onOpen: OpenHandler;
  onHover: HoverHandler;
}

const EGO_LEFT = 180;
const EGO_RIGHT = 720;
const EGO_STEP = 60;
const EGO_NODE_R = 11;

/** Ego view: the classes that use this class (left) and the classes it uses (right), with the ICP on each line. */
export function ClassCanvas({ ego, hoverId, zoom, onOpen, onHover }: ClassCanvasProps) {
  const rows = Math.max(ego.clients.length, ego.servers.length, 1);
  const H = Math.max(440, (rows - 1) * EGO_STEP + 200);
  const cy = H / 2 + 16;
  const fallback = `0 0 ${GRAPH_WIDTH} ${H}`;
  const { ref, box } = useFittedBox(ego, fallback);
  const hovering = hoverId !== null;
  const hot = ego.flags.length > 0;
  const rowY = (i: number, k: number): number => cy + (i - (k - 1) / 2) * EGO_STEP;

  const side = (list: typeof ego.clients, left: boolean) =>
    list.map((e, i) => {
      const x = left ? EGO_LEFT : EGO_RIGHT;
      const y = rowY(i, list.length);
      const flagged = e.flags.length > 0;
      const x1 = left ? x + EGO_NODE_R + 2 : C.x + 30;
      const x2 = left ? C.x - 30 : x - EGO_NODE_R - 2;
      const y1 = left ? y : cy;
      const y2 = left ? cy : y;
      const mx = (x1 + x2) / 2;
      const my = (y1 + y2) / 2;
      const d = `M${x1} ${y1} C${mx} ${y1} ${mx} ${y2} ${x2} ${y2}`;
      const on = hovering && (hoverId === e.id || hoverId === ego.id);
      const label = `${ego.label} ${left ? "is used by" : "uses"} ${e.label}: ICP ${icpText(e.link.icp)}. Press Enter to open the pair.`;
      const open = () => onOpen(e.pairAt, { x: mx, y: my });
      const lbx = left ? x - EGO_NODE_R - 10 : x + EGO_NODE_R + 10;
      const anchor = left ? "end" : "start";
      return (
        <g key={e.id}>
          <g
            className={`lk${on ? " on" : ""}`}
            role="button"
            tabIndex={0}
            aria-label={label}
            onClick={open}
            onKeyDown={activateOn(open)}
          >
            <path
              className="ln"
              d={d}
              fill="none"
              stroke={e.link.cycle ? "var(--high)" : "var(--accent)"}
              strokeOpacity={linkOpacity(e.link.icp)}
              strokeWidth={linkWidth(e.link.icp)}
              strokeDasharray={e.link.cycle ? "7 4" : undefined}
              markerEnd={e.link.cycle ? "url(#graph-arrow-hot)" : "url(#graph-arrow)"}
            />
            <path d={d} fill="none" stroke="transparent" strokeWidth={14} />
            <title>{label}</title>
          </g>
          <text className="ev" x={mx} y={my + 4} textAnchor="middle">
            {icpText(e.link.icp)}
          </text>
          <g
            className={`gn${on ? " on" : ""}`}
            role="button"
            tabIndex={0}
            aria-label={`Class ${e.label}${flagged ? ", hotspot" : ""}, in ${e.pkg || "the default package"}. Enter opens its couplings`}
            onClick={() => onOpen(e.at, { x, y })}
            onKeyDown={activateOn(() => onOpen(e.at, { x, y }))}
            {...hoverProps(e.id, onHover)}
          >
            <circle className="fr" cx={x} cy={y} r={EGO_NODE_R + 6} />
            <circle
              cx={x}
              cy={y}
              r={EGO_NODE_R}
              fill={flagged ? "var(--high-bg)" : "var(--surface)"}
              stroke={flagged ? "var(--high)" : "var(--ink-2)"}
              strokeWidth={flagged ? 2 : 1.3}
            />
            <circle cx={x} cy={y} r={2.6} fill={flagged ? "var(--high)" : "var(--ink-2)"} />
            <text className="lblm" x={lbx} y={y} textAnchor={anchor} dominantBaseline="middle">
              {e.label}
            </text>
            <text className="lbl2" x={lbx} y={y + 17} textAnchor={anchor} dominantBaseline="middle">
              {e.pkg}
            </text>
          </g>
        </g>
      );
    });

  return (
    <svg
      ref={ref}
      viewBox={box}
      role="group"
      aria-label={`Classes coupled to ${ego.label}`}
      tabIndex={-1}
      className={hovering ? "hov" : undefined}
    >
      <Defs />
      <g className={stageClass(zoom)} style={zoomStyle(zoom)}>
        <text className="colh" x={EGO_LEFT} y={34} textAnchor="middle">
          Used by {ego.clients.length + ego.clientsHidden}
        </text>
        <text className="colh" x={EGO_RIGHT} y={34} textAnchor="middle">
          Uses {ego.servers.length + ego.serversHidden}
        </text>
        {side(ego.clients, true)}
        {side(ego.servers, false)}
        <g>
          <circle
            cx={C.x}
            cy={cy}
            r={27}
            fill={hot ? "var(--high-bg)" : "var(--accent-weak)"}
            stroke={hot ? "var(--high)" : "var(--accent)"}
            strokeWidth={2}
          />
          <circle cx={C.x} cy={cy} r={5} fill={hot ? "var(--high)" : "var(--accent)"} />
          <text className="lblm big" x={C.x} y={cy + 50} textAnchor="middle">
            {ego.label}
          </text>
          <text className="lbl2" x={C.x} y={cy + 67} textAnchor="middle">
            {ego.pkg}
          </text>
        </g>
        {ego.clients.length + ego.servers.length === 0 && (
          <text className="lbl2" x={C.x} y={cy - 50} textAnchor="middle">
            No links at this ICP threshold.
          </text>
        )}
      </g>
    </svg>
  );
}

const PAIR_LEFT = 340;
const PAIR_RIGHT = 560;
const PAIR_STEP = 48;
const PAIR_TOP = 158;

export interface PairCanvasProps {
  client: string;
  server: string;
  detail: PairDetail;
  zoom: ZoomState | null;
}

/** Method view of one class pair: calling methods (left) to called methods (right). */
export function PairCanvas({ client, server, detail, zoom }: PairCanvasProps) {
  const groups = detail.status === "loaded" ? detail.groups : [];
  const callers = groups.map((g) => g.label);
  const callees = [...new Set(groups.flatMap((g) => g.callees))];
  const rows = Math.max(callers.length, callees.length, 1);
  const H = Math.max(300, 170 + rows * PAIR_STEP);
  const fallback = `0 0 ${GRAPH_WIDTH} ${H}`;
  const { ref, box } = useFittedBox(detail, fallback);
  const rowY = (i: number, k: number): number => PAIR_TOP + (i + (rows - k) / 2) * PAIR_STEP;
  const icp = detail.edge?.icp ?? 0;
  const kinds = detail.edge?.dependencyKinds ?? [];

  return (
    <svg ref={ref} viewBox={box} role="img" aria-label={`Method calls from ${classOf(client)} to ${classOf(server)}`} tabIndex={-1}>
      <Defs />
      <g className={stageClass(zoom)} style={zoomStyle(zoom)}>
        <text className="lblm big" x={PAIR_LEFT - 10} y={66} textAnchor="end">
          {classOf(client)}
        </text>
        <text className="lbl2" x={PAIR_LEFT - 10} y={84} textAnchor="end">
          {packageOf(client)}
        </text>
        <text className="lblm big" x={PAIR_RIGHT + 10} y={66} textAnchor="start">
          {classOf(server)}
        </text>
        <text className="lbl2" x={PAIR_RIGHT + 10} y={84} textAnchor="start">
          {packageOf(server)}
        </text>
        <path
          d={`M${PAIR_LEFT + 8} 60 L${PAIR_RIGHT - 12} 60`}
          stroke="var(--accent)"
          strokeWidth={linkWidth(icp)}
          fill="none"
          markerEnd="url(#graph-arrow)"
        />
        <text className="ev" x={C.x} y={46} textAnchor="middle">
          ICP {detail.edge ? icpText(icp) : "n/a"}
        </text>
        <text className="colh" x={PAIR_LEFT - 10} y={128} textAnchor="end">
          Calling methods
        </text>
        <text className="colh" x={PAIR_RIGHT + 10} y={128} textAnchor="start">
          Called methods
        </text>
        {detail.status === "not-loaded" && (
          <text className="lbl2" x={C.x} y={PAIR_TOP + 10} textAnchor="middle">
            Method-level data was not loaded. Only the type-level dependency is known
            {kinds.length ? `: ${kinds.map((k) => KIND_LABEL[k] ?? k).join(", ").toLowerCase()}` : ""}.
          </text>
        )}
        {detail.status === "loaded" && groups.length === 0 && (
          <text className="lbl2" x={C.x} y={PAIR_TOP + 10} textAnchor="middle">
            No call sites recorded for this pair. The dependency is type-level only.
          </text>
        )}
        {groups.flatMap((g, gi) =>
          g.callees.map((c) => {
            const y1 = rowY(gi, callers.length);
            const y2 = rowY(callees.indexOf(c), callees.length);
            return (
              <path
                key={`${g.caller}>${c}`}
                d={`M${PAIR_LEFT + 4} ${y1} C${C.x} ${y1} ${C.x} ${y2} ${PAIR_RIGHT - 6} ${y2}`}
                fill="none"
                stroke="var(--accent)"
                strokeOpacity={0.55}
                strokeWidth={1.6}
                markerEnd="url(#graph-arrow)"
              >
                <title>{`${g.label} calls ${c}`}</title>
              </path>
            );
          }),
        )}
        {callers.map((name, i) => (
          <g key={`c-${i}`}>
            <circle cx={PAIR_LEFT} cy={rowY(i, callers.length)} r={4} fill="var(--ink-2)" />
            <text className="lblm" x={PAIR_LEFT - 12} y={rowY(i, callers.length) + 4} textAnchor="end">
              <title>{name}</title>
              {shortMethod(name)}
            </text>
          </g>
        ))}
        {callees.map((name, i) => (
          <g key={`s-${i}`}>
            <circle cx={PAIR_RIGHT} cy={rowY(i, callees.length)} r={4} fill="var(--ink-2)" />
            <text className="lblm" x={PAIR_RIGHT + 12} y={rowY(i, callees.length) + 4} textAnchor="start">
              <title>{name}</title>
              {shortMethod(name)}
            </text>
          </g>
        ))}
      </g>
    </svg>
  );
}
