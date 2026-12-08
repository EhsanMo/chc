/**
 * Pure geometry for the relationship graph canvas: link curves, ring layout, label placement, node sizes.
 * No DOM and no React. Coordinates are SVG user units; the canvas fits its viewBox to the drawn content.
 */

export interface Pt {
  x: number;
  y: number;
}

/** Centre of the container ring; the default viewBox is GRAPH_WIDTH x GRAPH_HEIGHT around it. */
export const GRAPH_CENTER: Pt = { x: 450, y: 320 };
export const GRAPH_WIDTH = 900;
export const GRAPH_HEIGHT = 640;

const GOLDEN_ANGLE = 2.39996;

export function unitTowards(from: Pt, to: Pt): Pt {
  const d = Math.hypot(to.x - from.x, to.y - from.y);
  return d === 0 ? { x: 1, y: 0 } : { x: (to.x - from.x) / d, y: (to.y - from.y) / d };
}

/** Point on a quadratic curve p -> c -> q at parameter t in 0..1. */
export function quadPoint(p: Pt, c: Pt, q: Pt, t: number): Pt {
  const s = 1 - t;
  return {
    x: s * s * p.x + 2 * s * t * c.x + t * t * q.x,
    y: s * s * p.y + 2 * s * t * c.y + t * t * q.y,
  };
}

export interface CurveOptions {
  /** 0..1: how far the control point is pulled toward `center`. 0 gives a straight-ish bow. */
  pull: number;
  /** Perpendicular offset of the control point, so links between the same pair of nodes do not overlap. */
  bend: number;
  center: Pt;
  /** Distance kept between the start point and the start node's centre (its ring radius). */
  fromRadius: number;
  /** Distance kept between the end point and the end node's centre (its ring radius plus room for the arrow). */
  toRadius: number;
}

export interface LinkCurve {
  d: string;
  start: Pt;
  end: Pt;
  /** Midpoint of the drawn curve, where a weight label sits. */
  mid: Pt;
  /** Point 85% along the curve, near the arrow end. */
  nearEnd: Pt;
}

/** Quadratic link from p to q bowed toward `center`, stopping short of each node by its radius. */
export function linkCurve(p: Pt, q: Pt, o: CurveOptions): LinkCurve {
  const mx = (p.x + q.x) / 2;
  const my = (p.y + q.y) / 2;
  const dx = q.x - p.x;
  const dy = q.y - p.y;
  const len = Math.hypot(dx, dy) || 1;
  const control: Pt = {
    x: mx + (o.center.x - mx) * o.pull - (dy / len) * o.bend,
    y: my + (o.center.y - my) * o.pull + (dx / len) * o.bend,
  };
  const u = unitTowards(p, control);
  const v = unitTowards(q, control);
  const start = { x: p.x + u.x * o.fromRadius, y: p.y + u.y * o.fromRadius };
  const end = { x: q.x + v.x * o.toRadius, y: q.y + v.y * o.toRadius };
  return {
    d: `M${round1(start.x)} ${round1(start.y)} Q${round1(control.x)} ${round1(control.y)} ${round1(end.x)} ${round1(end.y)}`,
    start,
    end,
    mid: quadPoint(start, control, end, 0.5),
    nearEnd: quadPoint(start, control, end, 0.85),
  };
}

function round1(v: number): string {
  return (Math.round(v * 10) / 10).toFixed(1);
}

/**
 * Places nodes of the given radii around a ring, each taking an arc proportional to its diameter plus `gap`,
 * so large nodes never overlap their neighbours. The first node sits at 12 o'clock, the rest clockwise.
 * The ring grows with the nodes; `minRadius` keeps a sparse ring from collapsing. One node sits at the centre.
 */
export function arcRing(radii: readonly number[], gap: number, center: Pt, minRadius: number): { points: Pt[]; radius: number } {
  if (radii.length <= 1) return { points: radii.length === 1 ? [{ ...center }] : [], radius: 0 };
  const total = radii.reduce((sum, r) => sum + 2 * r + gap, 0);
  const radius = Math.max(minRadius, total / (2 * Math.PI));
  let used = -(2 * radii[0]! + gap) / 2;
  const points = radii.map((r) => {
    const span = 2 * r + gap;
    const a = -Math.PI / 2 + (2 * Math.PI * (used + span / 2)) / total;
    used += span;
    return { x: center.x + radius * Math.cos(a), y: center.y + radius * Math.sin(a) };
  });
  return { points, radius };
}

/** Gap between the frame circle and the satellite ring. */
export const SATELLITE_GAP = 44;

export interface AngledItem {
  id: string;
  angle: number;
}

/**
 * Sorts satellites by their preferred angle and pushes apart any two closer than `minSep` radians,
 * so their labels do not stack. Returns a new array in angle order.
 */
export function spreadAngles(items: readonly AngledItem[], minSep: number): AngledItem[] {
  const sorted = [...items].sort((p, q) => p.angle - q.angle);
  for (let i = 1; i < sorted.length; i++) {
    const prev = sorted[i - 1]!;
    const cur = sorted[i]!;
    if (cur.angle - prev.angle < minSep) cur.angle = prev.angle + minSep;
  }
  return sorted;
}

/** Angular gap used by spreadAngles: an even share of the circle, capped at 0.5 rad. */
export function satelliteSeparation(count: number): number {
  return Math.min((2 * Math.PI) / Math.max(count, 1), 0.5);
}

export type LabelAnchor = "start" | "middle" | "end";

export interface LabelSpot {
  x: number;
  y: number;
  anchor: LabelAnchor;
  /** dominant-baseline for the first line: 'hanging' grows downward, 'auto' sits above y, 'middle' centres on y. */
  baseline: "hanging" | "auto" | "middle";
  /** Vertical step from the first line to a second line, away from the node's own line of links. */
  step: number;
}

/**
 * Places a label just outside its node, along the ray from the ring centre, so it never sits on the links
 * that run toward the centre. `clearance` is the distance from the node centre to the label anchor.
 */
export function outwardLabel(center: Pt, node: Pt, clearance: number): LabelSpot {
  const u = unitTowards(center, node);
  const anchor: LabelAnchor = Math.abs(u.x) < 0.35 ? "middle" : u.x > 0 ? "start" : "end";
  const baseline = u.y > 0.5 ? "hanging" : u.y < -0.5 ? "auto" : "middle";
  return {
    x: node.x + u.x * clearance,
    y: node.y + u.y * clearance,
    anchor,
    baseline,
    step: u.y < -0.5 ? -18 : 18,
  };
}

/** Radius of a package node: grows with the square root of its class count. */
export function packageRadius(classCount: number): number {
  return 12 + 3.6 * Math.sqrt(Math.max(classCount, 0));
}

/** Radius of a class node: grows with its displayed link count, capped. */
export function classRadius(degree: number): number {
  return 9 + Math.min(7, Math.max(degree, 0));
}

/** Radius of a satellite (outside the viewed package) node. */
export function satelliteRadius(isClass: boolean): number {
  return isClass ? 8 : 15;
}

/** Inner dot offsets for the classes of a package: a golden-angle spiral kept inside radius `r`. */
export function classDots(count: number, r: number, center: Pt): Pt[] {
  return Array.from({ length: count }, (_, i) => {
    const rad = (r - 6) * Math.sqrt((i + 0.5) / count);
    const a = i * GOLDEN_ANGLE;
    return { x: center.x + rad * Math.cos(a), y: center.y + rad * Math.sin(a) };
  });
}

/** stroke-dasharray for the accent arc that shows a share 0..1 of a circle's circumference. */
export function arcDash(radius: number, share: number): string {
  const c = 2 * Math.PI * radius;
  const s = Math.min(Math.max(share, 0), 1);
  return `${(c * s).toFixed(1)} ${c.toFixed(1)}`;
}

/** Stroke width for a link of normalised strength 0..1. */
export function linkWidth(strength: number): number {
  return 1.2 + 5.5 * clamp01(strength);
}

/** Stroke opacity for a link of normalised strength 0..1. */
export function linkOpacity(strength: number): number {
  return 0.32 + 0.6 * clamp01(strength);
}

function clamp01(v: number): number {
  return Math.min(Math.max(v, 0), 1);
}

export interface Box {
  x: number;
  y: number;
  width: number;
  height: number;
}

/** viewBox string for a content box with `pad` user units around it. Empty boxes fall back to one unit. */
export function fitViewBox(box: Box, pad = 12): string {
  const w = Math.max(box.width, 1);
  const h = Math.max(box.height, 1);
  return `${round1(box.x - pad)} ${round1(box.y - pad)} ${round1(w + 2 * pad)} ${round1(h + 2 * pad)}`;
}
