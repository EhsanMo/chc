import { useState, type CSSProperties } from "react";
import { Link } from "react-router-dom";
import { useRunLink } from "../context/RunContext.js";
import { useData } from "../context/DataContext.js";
import { pairView, rollupByPackage, type PackageRollup } from "../lib/aggregations.js";
import { sortBy, type DetailSortDir } from "../lib/detailView.js";
import { scoreBarPct } from "../lib/rankingView.js";
import "./ranking.css";
import "./detail.css";

type PackageSortKey = "package" | "totalPairs" | "totalUses" | "avgIcp" | "avgCocc";

const SORT_VALUE: Record<PackageSortKey, (r: PackageRollup) => string | number> = {
  package: (r) => r.package,
  totalPairs: (r) => r.totalPairs,
  totalUses: (r) => r.totalUses,
  avgIcp: (r) => r.avgIcp,
  avgCocc: (r) => r.avgCocc,
};

/** Background tint for a value's share of its column maximum. The number is always printed, so the tint is not the only signal. */
function heatStyle(pct: number): CSSProperties {
  return { background: `color-mix(in srgb, var(--heat) ${pct * 0.35}%, transparent)` };
}

export function PackagesPage() {
  const bundle = useData();
  const link = useRunLink();
  const [sort, setSort] = useState<{ key: PackageSortKey; dir: DetailSortDir }>({ key: "totalPairs", dir: "desc" });
  if (!bundle) return null;

  const rollups = sortBy(Array.from(rollupByPackage(pairView(bundle)).values()), SORT_VALUE[sort.key], sort.dir);
  const maxIcp = Math.max(0, ...rollups.map((r) => r.avgIcp));
  const maxCocc = Math.max(0, ...rollups.map((r) => r.avgCocc));

  const onSort = (key: PackageSortKey) =>
    setSort((s) => (s.key === key ? { key, dir: s.dir === "asc" ? "desc" : "asc" } : { key, dir: key === "package" ? "asc" : "desc" }));

  const header = (label: string, key: PackageSortKey, className?: string) => {
    const active = sort.key === key;
    const ariaSort = active ? (sort.dir === "asc" ? "ascending" : "descending") : "none";
    return (
      <th className={className} aria-sort={ariaSort}>
        <button type="button" className="rk-sort" onClick={() => onSort(key)}>
          {label}
          {active && <span aria-hidden="true">{sort.dir === "asc" ? " ▲" : " ▼"}</span>}
        </button>
      </th>
    );
  };

  return (
    <div>
      <div className="pagehead">
        <div>
          <h1>Packages</h1>
          <p>Coupling rolled up per package of the client class. Select a package for its classes.</p>
        </div>
      </div>
      <section className="panel">
        <div className="scroll">
          <table className="tbl" aria-label="Packages">
            <thead>
              <tr>
                {header("Package", "package")}
                {header("Pairs", "totalPairs", "num")}
                {header("Uses", "totalUses", "num")}
                {header("Avg ICP", "avgIcp", "num")}
                {header("Avg CoCC", "avgCocc", "num")}
              </tr>
            </thead>
            <tbody>
              {rollups.map((r) => (
                <tr key={r.package}>
                  <td className="mono">
                    <Link to={link(`/packages/${encodeURIComponent(r.package)}`)} className="link">
                      {r.package}
                    </Link>
                  </td>
                  <td className="num">{r.totalPairs}</td>
                  <td className="num">{r.totalUses}</td>
                  <td className="num" style={heatStyle(scoreBarPct(r.avgIcp, maxIcp))}>
                    {r.avgIcp.toFixed(2)}
                  </td>
                  <td className="num" style={heatStyle(scoreBarPct(r.avgCocc, maxCocc))}>
                    {r.avgCocc.toFixed(2)}
                  </td>
                </tr>
              ))}
              {rollups.length === 0 && (
                <tr>
                  <td colSpan={5} className="dt-empty">
                    No package has a coupling pair in this run.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
        <div className="tfoot">
          <span>{`${rollups.length} packages`}</span>
          <span>Shading shows each value relative to the highest package in its column</span>
        </div>
      </section>
    </div>
  );
}
