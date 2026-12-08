export type DetailSortDir = "asc" | "desc";

/** Returns a sorted copy by one value per row; text compares by code unit, ties keep input order. */
export function sortBy<T>(rows: readonly T[], value: (row: T) => string | number, dir: DetailSortDir): T[] {
  const sign = dir === "asc" ? 1 : -1;
  return [...rows].sort((a, b) => {
    const x = value(a);
    const y = value(b);
    return sign * (x < y ? -1 : x > y ? 1 : 0);
  });
}

/** Link to the graph page with one edge focused, in the `?at=e:<client>><server>` form the graph reads. */
export function graphEdgeHref(graphPath: string, client: string, server: string): string {
  return `${graphPath}?at=e:${encodeURIComponent(client)}>${encodeURIComponent(server)}`;
}

/** Link to the graph page with one class focused, in the `?at=c:<fqn>` form the graph reads. */
export function graphClassHref(graphPath: string, fqn: string): string {
  return `${graphPath}?at=c:${encodeURIComponent(fqn)}`;
}
