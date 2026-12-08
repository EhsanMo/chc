import type { GraphEdge, HotspotDigestEntry, MethodEdge } from "../types/contract.gen.js";
import { packageOf } from "./aggregations.js";

export const NO_ENCLOSING_CALLABLE = "<no-enclosing-callable>";

export type HotspotFlag = HotspotDigestEntry["flags"][number];

export interface MethodGroup {
  caller: string;
  /** Display text; "(outside any method)" for the no-enclosing-callable marker. */
  label: string;
  callees: string[];
}

function byText(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

/** Every class FQN the bundle names: graph endpoints plus the audited classes. */
export function knownClasses(graph: Pick<GraphEdge, "client" | "server">[], classFqns: string[]): Set<string> {
  const known = new Set<string>(classFqns);
  for (const e of graph) {
    known.add(e.client);
    known.add(e.server);
  }
  return known;
}

/**
 * Package of a class FQN. Nested classes (`pkg.Outer.Inner`) belong to the package of their outermost
 * known class: strip segments while the prefix is itself a known class, then strip one more segment.
 */
export function packageOfClass(fqn: string, known: ReadonlySet<string>): string {
  let cls = fqn;
  let parent = packageOf(cls);
  while (known.has(parent)) {
    cls = parent;
    parent = packageOf(cls);
  }
  return packageOf(cls);
}

/** Method call sites for one (client, server) pair, grouped by caller. */
export function methodsFor(methods: MethodEdge[], client: string, server: string): MethodGroup[] {
  const byCaller = new Map<string, Set<string>>();
  for (const m of methods) {
    if (m.client !== client || m.server !== server) continue;
    const set = byCaller.get(m.caller) ?? new Set<string>();
    set.add(m.callee);
    byCaller.set(m.caller, set);
  }
  return Array.from(byCaller.entries())
    .sort(([a], [b]) => byText(a, b))
    .map(([caller, callees]) => ({
      caller,
      label: caller === NO_ENCLOSING_CALLABLE ? "(outside any method)" : caller,
      callees: Array.from(callees).sort(byText),
    }));
}
