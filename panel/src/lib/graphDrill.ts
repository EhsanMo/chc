/**
 * Drill-down model for the relationship graph: root -> package -> subpackage -> class (ego view) -> pair.
 *
 * Pure functions over a Bundle. Class and package ids are relative to `scope.root`, the longest package prefix
 * shared by every known class. Levels are addressed by an `at` string: '' (root), 'p:<pkg>', 'c:<classId>',
 * 'e:<clientId>><serverId>'. Package matching always works on whole segments ('owner' is not a prefix of 'owner2').
 */
import type { Bundle } from "../types/bundle.js";
import type { GraphEdge, MethodEdge } from "../types/contract.gen.js";
import { classOf, packageOf } from "./aggregations.js";
import { knownClasses, methodsFor, packageOfClass } from "./graphModel.js";
import type { HotspotFlag, MethodGroup } from "./graphModel.js";

/** Container links kept after ranking; the rest are reported as hidden. */
export const MAX_LINKS = 40;
/** Classes listed per side of the ego view; the rest are reported as hidden. */
export const EGO_CAP = 12;
const FIND_LIMIT = 20;
const EPS = 1e-9;

export interface DrillScope {
  /** Absolute common package prefix of all known classes, "" when none is shared. */
  readonly root: string;
  /** Known class ids (relative to root), sorted. */
  readonly classes: readonly string[];
  readonly known: ReadonlySet<string>;
  /** Packages that hold classes, every ancestor included, relative to root. Never contains "". */
  readonly packages: ReadonlySet<string>;
  /** Graph edges with client and server relative to root. Includes uses=false rows; views filter them. */
  readonly edges: GraphEdge[];
  /** Call-site rows with absolute names, or null when methods.jsonl was not loaded. */
  readonly methods: MethodEdge[] | null;
  /** Digest flags keyed by relative class or package id. */
  readonly flags: ReadonlyMap<string, readonly HotspotFlag[]>;
  /** Packages named by a PACKAGE_CYCLE hotspot (a member's own package, or the member when it is a package). */
  readonly cyclePackages: ReadonlySet<string>;
}

export interface ViewOptions {
  /** Hide links with ICP below this value. */
  minIcp: number;
  /** Mark links that cross between two cycle packages. When false, no link is marked. */
  showCycles: boolean;
  /** Keep classes that have no displayed link. */
  includeIsolated: boolean;
}

export type ViewFilters = Partial<ViewOptions>;

export const DEFAULT_VIEW_OPTIONS: ViewOptions = { minIcp: 0, showCycles: true, includeIsolated: true };

export type DrillLevel =
  | { kind: "root" }
  | { kind: "package"; pkg: string }
  | { kind: "class"; id: string }
  | { kind: "pair"; client: string; server: string };

export const ROOT_LEVEL: DrillLevel = { kind: "root" };

export interface Crumb {
  label: string;
  at: string;
}

export interface DrillNode {
  id: string;
  label: string;
  kind: "package" | "class" | "satellite";
  /** The `at` a click on this node drills to ('p:' for packages, 'c:' for classes). */
  at: string;
  classCount: number;
  /** Digest flags on the node itself (a class, or a package entity such as a PACKAGE_CYCLE package). */
  flags: HotspotFlag[];
  /** Packages: classes inside that carry digest flags. Always 0 for classes. */
  hotspotClasses: number;
  /** Packages: the package is named by a PACKAGE_CYCLE hotspot. Classes: their package is. */
  inCycle: boolean;
  /** Packages and satellite packages: share of class pairs that stay inside, 0..1. Null for classes. */
  insideShare: number | null;
  /** Class pairs whose both ends fall inside this node. */
  insidePairs: number;
  /** Displayed links touching this node. */
  degree: number;
}

export interface DrillLink {
  id: string;
  /** `a` uses `b`: a is the client side. */
  a: string;
  b: string;
  /** Which end is a satellite (outside the viewed package), if any. */
  satelliteEnd: "a" | "b" | null;
  /** 'pairs': weight is the number of class pairs. 'icp': both ends are single classes, weight is their ICP. */
  weightKind: "pairs" | "icp";
  weight: number;
  /** Ranking value used for the cap and for stroke width. Normalised within each weight kind, 0..1. */
  strength: number;
  /** Underlying class pairs, ICP descending. */
  pairs: GraphEdge[];
  icpSum: number;
  icpMax: number;
  cycle: boolean;
  /** 'e:' level for a link between two single classes, else null. */
  at: string | null;
}

export interface ContainerStats {
  classes: number;
  inside: number;
  out: number;
  inn: number;
  /** inside / (inside + out + in), 1 when there are no pairs. */
  kept: number;
}

export interface ContainerView {
  /** Viewed package, relative to root; "" for the root. */
  pkg: string;
  /** Subpackages, then classes, then satellites. */
  nodes: DrillNode[];
  links: DrillLink[];
  /** Links before the cap. */
  totalLinks: number;
  hiddenLinks: number;
  stats: ContainerStats;
}

export interface EgoLink {
  icp: number;
  ca: number;
  cm: number;
  kinds: GraphEdge["dependencyKinds"];
  cycle: boolean;
}

export interface EgoEntry {
  id: string;
  /** Class name as written in source, keeping outer classes (`Outer.Inner`). */
  label: string;
  /** Package of the outermost enclosing class. */
  pkg: string;
  /** 'c:' level of the other class. */
  at: string;
  /** 'e:' level of the pair. */
  pairAt: string;
  flags: HotspotFlag[];
  link: EgoLink;
}

export interface EgoView {
  id: string;
  label: string;
  pkg: string;
  flags: HotspotFlag[];
  /** Classes that use this class, ICP descending. */
  clients: EgoEntry[];
  /** Classes this class uses, ICP descending. */
  servers: EgoEntry[];
  clientsHidden: number;
  serversHidden: number;
}

export type PairDetail =
  | { status: "not-loaded"; edge: GraphEdge | null }
  | { status: "loaded"; edge: GraphEdge | null; groups: MethodGroup[]; callSites: number };

export interface ClassHit {
  id: string;
  fqn: string;
  at: string;
}

function byText(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

function sharedLength(a: string[], b: string[]): number {
  let i = 0;
  while (i < a.length && i < b.length && a[i] === b[i]) i++;
  return i;
}

/** Longest package prefix (whole segments) shared by the packages of all known classes. */
function commonPackage(absKnown: ReadonlySet<string>): string {
  let common: string[] | null = null;
  for (const c of absKnown) {
    const pkg = packageOfClass(c, absKnown);
    const segs = pkg === "" ? [] : pkg.split(".");
    common = common === null ? segs : common.slice(0, sharedLength(common, segs));
  }
  return (common ?? []).join(".");
}

export function buildScope(bundle: Bundle): DrillScope {
  const absKnown = knownClasses(
    bundle.graph,
    bundle.audit.classMetrics.map((m) => m.classFqn),
  );
  const root = commonPackage(absKnown);
  const rel = (fqn: string): string => {
    if (root === "") return fqn;
    if (fqn === root) return "";
    return fqn.startsWith(`${root}.`) ? fqn.slice(root.length + 1) : fqn;
  };
  const known = new Set(Array.from(absKnown, rel));
  const classes = Array.from(known).sort(byText);

  const packages = new Set<string>();
  for (const c of classes) {
    for (let p = packageOfClass(c, known); p !== ""; p = packageOf(p)) packages.add(p);
  }

  const flags = new Map<string, HotspotFlag[]>();
  for (const d of bundle.audit.hotspotDigest) {
    const id = rel(d.entity);
    flags.set(id, Array.from(new Set([...(flags.get(id) ?? []), ...d.flags])));
  }

  const cyclePackages = new Set<string>();
  for (const h of bundle.audit.hotspots) {
    if (h.type !== "PACKAGE_CYCLE") continue;
    for (const m of h.members) {
      const id = rel(m);
      cyclePackages.add(known.has(id) ? packageOfClass(id, known) : id);
    }
  }

  const edges = bundle.graph.map((e) => ({ ...e, client: rel(e.client), server: rel(e.server) }));
  return { root, classes, known, packages, edges, methods: bundle.methods, flags, cyclePackages };
}

/** Absolute FQN of a relative id. */
export function fqnOf(scope: DrillScope, id: string): string {
  if (scope.root === "") return id;
  if (id === "") return scope.root;
  return `${scope.root}.${id}`;
}

function pkgOf(scope: DrillScope, id: string): string {
  return packageOfClass(id, scope.known);
}

/** Class name below its package, so a nested class reads `Outer.Inner` rather than `Inner`. */
export function classLabel(scope: DrillScope, id: string): string {
  const pkg = pkgOf(scope, id);
  return pkg === "" ? id : id.slice(pkg.length + 1);
}

function subpackagesOf(scope: DrillScope, p: string): string[] {
  return Array.from(scope.packages).filter((q) => packageOf(q) === p).sort(byText);
}

/** A package with one subpackage and no classes of its own adds no level to drill through. */
function isPassThrough(scope: DrillScope, p: string): boolean {
  return p !== "" && subpackagesOf(scope, p).length === 1 && !scope.classes.some((c) => pkgOf(scope, c) === p);
}

/** Follows single-child package chains down to the first package that branches or holds classes. */
function descend(scope: DrillScope, p: string): string {
  let cur = p;
  while (isPassThrough(scope, cur)) cur = subpackagesOf(scope, cur)[0]!;
  return cur;
}

/** The parent package, skipping pass-through ancestors that descend() would skip on the way back down. */
function ascend(scope: DrillScope, p: string): string {
  let up = packageOf(p);
  while (isPassThrough(scope, up)) up = packageOf(up);
  return up;
}

/** A satellite package named relative to the viewed package X: the leading segments both share are dropped. */
function withoutSharedPrefix(id: string, X: string): string {
  const segs = id.split(".");
  return segs.slice(sharedLength(segs, X.split("."))).join(".");
}

/** Id is inside package X (X === "" is the root and holds everything). Segment-aware. */
function inSub(scope: DrillScope, id: string, X: string): boolean {
  if (X === "") return true;
  const p = pkgOf(scope, id);
  return p === X || p.startsWith(`${X}.`);
}

/** Known classes (relative ids) inside package pkg, subpackages included. */
export function classesIn(scope: DrillScope, pkg: string): string[] {
  return scope.classes.filter((id) => inSub(scope, id, pkg));
}

/** The child of package X that contains id, or id itself when it is a class directly in X. */
function childOf(scope: DrillScope, X: string, id: string): string {
  const p = pkgOf(scope, id);
  if (p === X) return id;
  const rest = X === "" ? p : p.slice(X.length + 1);
  return (X === "" ? "" : `${X}.`) + rest.split(".")[0];
}

/** The satellite for an end outside X: the node at the level of X's nearest ancestor that contains it. */
function satOf(scope: DrillScope, X: string, id: string): string {
  let A = packageOf(X);
  while (A !== "" && !inSub(scope, id, A)) A = packageOf(A);
  return childOf(scope, A, id);
}

function isCyclePair(scope: DrillScope, e: GraphEdge): boolean {
  const a = pkgOf(scope, e.client);
  const b = pkgOf(scope, e.server);
  return a !== b && scope.cyclePackages.has(a) && scope.cyclePackages.has(b);
}

function activeEdges(scope: DrillScope, minIcp: number): GraphEdge[] {
  return scope.edges.filter((e) => e.uses && e.icp >= minIcp - EPS);
}

function resolveOptions(filters: ViewFilters | undefined): ViewOptions {
  return { ...DEFAULT_VIEW_OPTIONS, ...filters };
}

function statsOf(scope: DrillScope, X: string, edges: GraphEdge[]): ContainerStats {
  let inside = 0;
  let out = 0;
  let inn = 0;
  for (const e of edges) {
    const a = inSub(scope, e.client, X);
    const b = inSub(scope, e.server, X);
    if (a && b) inside++;
    else if (a) out++;
    else if (b) inn++;
  }
  const all = inside + out + inn;
  return {
    classes: scope.classes.filter((id) => inSub(scope, id, X)).length,
    inside,
    out,
    inn,
    kept: all === 0 ? 1 : inside / all,
  };
}

interface RawLink {
  a: string;
  b: string;
  satelliteEnd: "a" | "b" | null;
  pairs: GraphEdge[];
}

/**
 * Package view: the subpackages and classes directly inside `pkg` (or the root), with every edge that touches
 * the package mapped to its display nodes. Edges between two classes of one node count as kept inside.
 */
export function containerView(scope: DrillScope, pkg: string, filters?: ViewFilters): ContainerView {
  const opts = resolveOptions(filters);
  const X = pkg;
  const edges = activeEdges(scope, opts.minIcp);
  const insidePairs = new Map<string, number>();
  const raw = new Map<string, RawLink>();

  const addPair = (a: string, b: string, satelliteEnd: "a" | "b" | null, e: GraphEdge): void => {
    const key = `${a}\n${b}`;
    const link = raw.get(key) ?? { a, b, satelliteEnd, pairs: [] };
    link.pairs.push(e);
    raw.set(key, link);
  };

  for (const e of edges) {
    const ci = inSub(scope, e.client, X);
    const si = inSub(scope, e.server, X);
    if (ci && si) {
      const a = childOf(scope, X, e.client);
      const b = childOf(scope, X, e.server);
      if (a === b) insidePairs.set(a, (insidePairs.get(a) ?? 0) + 1);
      else addPair(a, b, null, e);
    } else if (ci) {
      addPair(childOf(scope, X, e.client), satOf(scope, X, e.server), "b", e);
    } else if (si) {
      addPair(satOf(scope, X, e.client), childOf(scope, X, e.server), "a", e);
    }
  }

  const built = Array.from(raw.values()).map((l) => {
    const pairs = [...l.pairs].sort((p, q) => q.icp - p.icp || byText(p.client, q.client) || byText(p.server, q.server));
    const bothClasses = scope.known.has(l.a) && scope.known.has(l.b);
    return { ...l, pairs, bothClasses };
  });
  const weightOf = (l: { bothClasses: boolean; pairs: GraphEdge[] }): number =>
    l.bothClasses ? l.pairs[0]!.icp : l.pairs.length;
  const maxByKind = (classKind: boolean): number =>
    built.filter((l) => l.bothClasses === classKind).reduce((m, l) => Math.max(m, weightOf(l)), 1);
  const maxPairs = maxByKind(false);
  const maxIcp = maxByKind(true);

  const ranked = built
    .map((l) => {
      const weight = weightOf(l);
      const cycle = opts.showCycles && l.pairs.some((e) => isCyclePair(scope, e));
      return {
        id: `${l.a} -> ${l.b}`,
        a: l.a,
        b: l.b,
        satelliteEnd: l.satelliteEnd,
        weightKind: l.bothClasses ? ("icp" as const) : ("pairs" as const),
        weight,
        strength: l.bothClasses ? weight / maxIcp : weight / maxPairs,
        pairs: l.pairs,
        icpSum: l.pairs.reduce((s, e) => s + e.icp, 0),
        icpMax: Math.max(...l.pairs.map((e) => e.icp)),
        cycle,
        at: l.bothClasses ? `e:${l.a}>${l.b}` : null,
      } satisfies DrillLink;
    })
    .sort((p, q) => q.strength - p.strength || byText(p.id, q.id));

  const links = ranked.slice(0, MAX_LINKS);
  const degree = new Map<string, number>();
  for (const l of links) {
    degree.set(l.a, (degree.get(l.a) ?? 0) + 1);
    degree.set(l.b, (degree.get(l.b) ?? 0) + 1);
  }

  const subpackages = Array.from(scope.packages)
    .filter((p) => packageOf(p) === X)
    .sort(byText);
  let classKids = scope.classes.filter((c) => pkgOf(scope, c) === X);
  if (!opts.includeIsolated) classKids = classKids.filter((c) => degree.has(c));
  const satellites = Array.from(
    new Set(links.flatMap((l) => (l.satelliteEnd === "a" ? [l.a] : l.satelliteEnd === "b" ? [l.b] : []))),
  ).sort(byText);

  const stats = statsOf(scope, X, edges);
  const cyclePkgs = scope.cyclePackages;
  const makeNode = (id: string, satellite: boolean): DrillNode => {
    const isClass = scope.known.has(id);
    const target = isClass ? id : descend(scope, id);
    return {
      id,
      label: !isClass && satellite ? withoutSharedPrefix(id, X) : `${classOf(id)}${target.slice(id.length)}`,
      kind: satellite ? "satellite" : isClass ? "class" : "package",
      at: `${isClass ? "c" : "p"}:${target}`,
      classCount: isClass ? 1 : scope.classes.filter((c) => inSub(scope, c, id)).length,
      flags: [...(scope.flags.get(id) ?? [])],
      hotspotClasses: isClass
        ? 0
        : scope.classes.filter((c) => inSub(scope, c, id) && (scope.flags.get(c)?.length ?? 0) > 0).length,
      inCycle: isClass ? cyclePkgs.has(pkgOf(scope, id)) : cyclePkgs.has(id),
      insideShare: isClass ? null : statsOf(scope, id, edges).kept,
      insidePairs: insidePairs.get(id) ?? 0,
      degree: degree.get(id) ?? 0,
    };
  };
  const nodes = [
    ...subpackages.map((id) => makeNode(id, false)),
    ...classKids.map((id) => makeNode(id, false)),
    ...satellites.map((id) => makeNode(id, true)),
  ];

  return {
    pkg: X,
    nodes,
    links,
    totalLinks: ranked.length,
    hiddenLinks: ranked.length - links.length,
    stats,
  };
}

/** Ego view of one class: the classes that use it (left) and the classes it uses (right), ICP descending. */
export function egoView(scope: DrillScope, id: string, filters?: ViewFilters): EgoView {
  const opts = resolveOptions(filters);
  const edges = activeEdges(scope, opts.minIcp);
  const entry = (e: GraphEdge, other: string): EgoEntry => ({
    id: other,
    label: classLabel(scope, other),
    pkg: pkgOf(scope, other),
    at: `c:${other}`,
    pairAt: `e:${e.client}>${e.server}`,
    flags: [...(scope.flags.get(other) ?? [])],
    link: {
      icp: e.icp,
      ca: e.ca,
      cm: e.cm,
      kinds: e.dependencyKinds,
      cycle: opts.showCycles && isCyclePair(scope, e),
    },
  });
  const byIcp = (p: EgoEntry, q: EgoEntry): number => q.link.icp - p.link.icp || byText(p.id, q.id);
  const clients = edges.filter((e) => e.server === id).map((e) => entry(e, e.client)).sort(byIcp);
  const servers = edges.filter((e) => e.client === id).map((e) => entry(e, e.server)).sort(byIcp);
  return {
    id,
    label: classLabel(scope, id),
    pkg: pkgOf(scope, id),
    flags: [...(scope.flags.get(id) ?? [])],
    clients: clients.slice(0, EGO_CAP),
    servers: servers.slice(0, EGO_CAP),
    clientsHidden: Math.max(0, clients.length - EGO_CAP),
    serversHidden: Math.max(0, servers.length - EGO_CAP),
  };
}

/**
 * Method call sites of one (client, server) pair. `not-loaded` when the bundle has no methods.jsonl; `loaded`
 * with empty groups when it was read and recorded no call sites for this pair.
 */
export function pairDetail(scope: DrillScope, client: string, server: string): PairDetail {
  const edge = scope.edges.find((e) => e.client === client && e.server === server) ?? null;
  if (scope.methods === null) return { status: "not-loaded", edge };
  const groups = methodsFor(scope.methods, fqnOf(scope, client), fqnOf(scope, server));
  return {
    status: "loaded",
    edge,
    groups,
    callSites: groups.reduce((n, g) => n + g.callees.length, 0),
  };
}

/** Parses an `at` string. Malformed input and ids that are not in the scope resolve to the root; never throws. */
export function parseAt(scope: DrillScope, at: string | null | undefined): DrillLevel {
  if (typeof at !== "string") return ROOT_LEVEL;
  if (at.startsWith("p:")) {
    const pkg = at.slice(2);
    return pkg !== "" && scope.packages.has(pkg) ? { kind: "package", pkg: descend(scope, pkg) } : ROOT_LEVEL;
  }
  if (at.startsWith("c:")) {
    const id = at.slice(2);
    return scope.known.has(id) ? { kind: "class", id } : ROOT_LEVEL;
  }
  if (at.startsWith("e:")) {
    const body = at.slice(2);
    const cut = body.indexOf(">");
    if (cut < 0) return ROOT_LEVEL;
    const client = body.slice(0, cut);
    const server = body.slice(cut + 1);
    return scope.known.has(client) && scope.known.has(server) ? { kind: "pair", client, server } : ROOT_LEVEL;
  }
  return ROOT_LEVEL;
}

export function formatAt(level: DrillLevel): string {
  switch (level.kind) {
    case "root":
      return "";
    case "package":
      return `p:${level.pkg}`;
    case "class":
      return `c:${level.id}`;
    case "pair":
      return `e:${level.client}>${level.server}`;
  }
}

function packageLevel(pkg: string): DrillLevel {
  return pkg === "" ? ROOT_LEVEL : { kind: "package", pkg };
}

/** The parent level: pair -> client class, class -> its package, package -> parent package. Root stays root. */
export function upOf(scope: DrillScope, level: DrillLevel): DrillLevel {
  switch (level.kind) {
    case "root":
      return ROOT_LEVEL;
    case "pair":
      return { kind: "class", id: level.client };
    case "class":
      return packageLevel(pkgOf(scope, level.id));
    case "package":
      return packageLevel(ascend(scope, level.pkg));
  }
}

function segmentCount(pkg: string): number {
  return pkg === "" ? 0 : pkg.split(".").length;
}

/** Depth in the drill tree: root 0, package by its segments, class one below its package, pair two below its client's package. */
export function depthOf(scope: DrillScope, level: DrillLevel): number {
  switch (level.kind) {
    case "root":
      return 0;
    case "package":
      return segmentCount(level.pkg);
    case "class":
      return segmentCount(pkgOf(scope, level.id)) + 1;
    case "pair":
      return segmentCount(pkgOf(scope, level.client)) + 2;
  }
}

/** Breadcrumb trail from the root to the level. The last crumb's `at` is the level itself. */
export function crumbsOf(scope: DrillScope, level: DrillLevel): Crumb[] {
  const crumbs: Crumb[] = [{ label: scope.root === "" ? "(default package)" : scope.root, at: "" }];
  const pkg =
    level.kind === "package"
      ? level.pkg
      : level.kind === "class"
        ? pkgOf(scope, level.id)
        : level.kind === "pair"
          ? pkgOf(scope, level.client)
          : "";
  let acc = "";
  for (const seg of pkg === "" ? [] : pkg.split(".")) {
    acc = acc === "" ? seg : `${acc}.${seg}`;
    if (isPassThrough(scope, acc)) continue;
    const from = crumbs.length > 1 ? crumbs[crumbs.length - 1]!.at.slice(2) : "";
    crumbs.push({ label: from === "" ? acc : acc.slice(from.length + 1), at: `p:${acc}` });
  }
  if (level.kind === "class") crumbs.push({ label: classOf(level.id), at: `c:${level.id}` });
  if (level.kind === "pair") {
    crumbs.push({ label: classOf(level.client), at: `c:${level.client}` });
    crumbs.push({ label: classOf(level.server), at: formatAt(level) });
  }
  return crumbs;
}

/** Case-insensitive substring search over class FQNs. Returns at most 20 hits in id order. */
export function findClasses(scope: DrillScope, query: string): ClassHit[] {
  const q = query.trim().toLowerCase();
  if (q === "") return [];
  const hits: ClassHit[] = [];
  for (const id of scope.classes) {
    const fqn = fqnOf(scope, id);
    if (!fqn.toLowerCase().includes(q)) continue;
    hits.push({ id, fqn, at: `c:${id}` });
    if (hits.length === FIND_LIMIT) break;
  }
  return hits;
}
