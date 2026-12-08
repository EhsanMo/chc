import { useState, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { useData } from "../context/DataContext.js";
import { useRunLink } from "../context/RunContext.js";
import { classOf, packageOf } from "../lib/aggregations.js";
import { useColumnChoice, type ColumnDef } from "../lib/columnPicker.js";
import { toNum } from "../lib/parseReport.js";
import {
  METRICS_PAGE_SIZE,
  barPct,
  maxOf,
  nextSort,
  numOrNull,
  pageRows,
  shareTone,
  sortBy,
  type SortState,
} from "../lib/metricsView.js";
import { pageWindow } from "../lib/rankingView.js";
import { ColumnPicker } from "../components/ColumnPicker.js";
import { FilterBar, MetricBar, Pager, SortHeader } from "../components/MetricsControls.js";
import { MetricsTabs } from "../components/MetricsTabs.js";
import type { ClassMetricsRow } from "../types/contract.gen.js";

/** Bars scale to the largest value in the whole audit, so they do not rescale while filtering. */
type Max = Record<"cbo" | "rfc" | "lcom" | "wmc", number>;

interface MetricColumn extends ColumnDef<ClassMetricsRow> {
  cell: (r: ClassMetricsRow, max: Max) => ReactNode;
}

/** The name column is always shown and sorts by class name. */
const NAME = "classFqn";
const nameValue = (r: ClassMetricsRow) => r.classFqn;

const barCell = (key: keyof Max) => (r: ClassMetricsRow, max: Max) => (
  <MetricBar label={String(r[key])} pct={barPct(r[key], max[key])} tone={shareTone(r[key], max[key])} />
);
const plain = (get: (r: ClassMetricsRow) => number) => (r: ClassMetricsRow) => String(get(r));
const fixed3 = (get: (r: ClassMetricsRow) => ClassMetricsRow["d"]) => (r: ClassMetricsRow) => toNum(get(r)).toFixed(3);

/** Table column order: the defaults first, in today's order, then the rest by group. */
const COLUMNS: MetricColumn[] = [
  { key: "cbo", label: "CBO", group: "Coupling", numeric: true, value: (r) => r.cbo, cell: barCell("cbo") },
  { key: "rfc", label: "RFC", group: "Complexity and cohesion", numeric: true, value: (r) => r.rfc, cell: barCell("rfc") },
  { key: "lcom", label: "LCOM", group: "Complexity and cohesion", numeric: true, value: (r) => r.lcom, cell: barCell("lcom") },
  { key: "wmc", label: "WMC", group: "Complexity and cohesion", numeric: true, value: (r) => r.wmc, cell: barCell("wmc") },
  { key: "ca", label: "Ca", group: "Coupling", numeric: true, value: (r) => r.ca, cell: plain((r) => r.ca) },
  { key: "ce", label: "Ce", group: "Coupling", numeric: true, value: (r) => r.ce, cell: plain((r) => r.ce) },
  {
    key: "instability",
    label: "Instability",
    group: "Coupling",
    numeric: true,
    value: (r) => numOrNull(r.instability),
    cell: (r) => <MetricBar label={toNum(r.instability).toFixed(2)} pct={barPct(numOrNull(r.instability), 1)} />,
  },
  { key: "cboPrime", label: "CBO'", group: "Coupling", numeric: true, value: (r) => r.cboPrime, cell: plain((r) => r.cboPrime) },
  { key: "d", label: "D", group: "Coupling", numeric: true, value: (r) => numOrNull(r.d), cell: fixed3((r) => r.d) },
  { key: "dlre", label: "DLRE", group: "Coupling", numeric: true, value: (r) => numOrNull(r.dlre), cell: fixed3((r) => r.dlre) },
  { key: "ds", label: "DS", group: "Coupling", numeric: true, value: (r) => numOrNull(r.ds), cell: fixed3((r) => r.ds) },
  {
    key: "publicApiSurface",
    label: "Public API surface",
    group: "Coupling",
    numeric: true,
    value: (r) => r.publicApiSurface,
    cell: plain((r) => r.publicApiSurface),
  },
  { key: "wmc_cc", label: "WMC_CC", group: "Complexity and cohesion", numeric: true, value: (r) => r.wmc_cc, cell: plain((r) => r.wmc_cc) },
  { key: "noc", label: "NOC", group: "Inheritance", numeric: true, value: (r) => r.noc, cell: plain((r) => r.noc) },
  { key: "dit", label: "DIT", group: "Inheritance", numeric: true, value: (r) => r.dit, cell: plain((r) => r.dit) },
  {
    key: "abstractness",
    label: "Abstractness",
    group: "Design",
    value: (r) => r.abstractness,
    cell: (r) => r.abstractness.toLowerCase(),
  },
];

const ALL_KEYS = COLUMNS.map((c) => c.key);
const DEFAULT_KEYS = ["cbo", "rfc", "lcom", "wmc", "ca", "ce", "instability"];
const valueOf = (key: string) => COLUMNS.find((c) => c.key === key)?.value ?? nameValue;

export default function ClassMetricsPage() {
  const bundle = useData();
  const link = useRunLink();
  const choice = useColumnChoice("classes", ALL_KEYS, DEFAULT_KEYS);
  const [sortState, setSort] = useState<SortState<string>>({ key: "cbo", dir: "desc" });
  const [filter, setFilter] = useState("");
  const [page, setPage] = useState(1);
  if (!bundle) return null;

  const shown = COLUMNS.filter((c) => choice.isOn(c.key));
  // A sort on a hidden column falls back to CBO, or else the first shown column, in descending order.
  const sort: SortState<string> =
    sortState.key === NAME || choice.isOn(sortState.key)
      ? sortState
      : { key: choice.isOn("cbo") ? "cbo" : (shown[0]?.key ?? NAME), dir: "desc" };

  const all = bundle.audit.classMetrics;
  const q = filter.trim().toLowerCase();
  const filtered = q ? all.filter((r) => r.classFqn.toLowerCase().includes(q)) : all;
  const sorted = sortBy(filtered, valueOf(sort.key), sort.dir);
  const win = pageWindow(sorted.length, page, METRICS_PAGE_SIZE);
  const visible = pageRows(sorted, win);

  const max: Max = {
    cbo: maxOf(all.map((r) => r.cbo)),
    rfc: maxOf(all.map((r) => r.rfc)),
    lcom: maxOf(all.map((r) => r.lcom)),
    wmc: maxOf(all.map((r) => r.wmc)),
  };

  const onSort = (key: string) => setSort(nextSort(sort, key));
  const onFilter = (v: string) => {
    setFilter(v);
    setPage(1);
  };

  return (
    <div className="mt-stack">
      <MetricsTabs />
      <section className="panel" aria-labelledby="classes-title">
        <header>
          <div>
            <h2 id="classes-title">Classes</h2>
            <p>
              Per-class coupling and complexity. Bars scale to the largest value in the audit: red above 80% of it, amber above 50%.
            </p>
          </div>
        </header>
        <FilterBar label="Filter by class" value={filter} onChange={onFilter}>
          <ColumnPicker columns={COLUMNS} choice={choice} />
        </FilterBar>
        <div className="scroll">
          <table className="tbl">
            <thead>
              <tr>
                <SortHeader label="Class" sortKey={NAME} sort={sort} onSort={onSort} />
                {shown.map((c) => (
                  <SortHeader key={c.key} label={c.label} sortKey={c.key} sort={sort} onSort={onSort} numeric={c.numeric} />
                ))}
              </tr>
            </thead>
            <tbody>
              {visible.map((r) => {
                const pkg = packageOf(r.classFqn);
                return (
                  <tr key={r.classFqn}>
                    <td>
                      <Link
                        className="mono"
                        to={link(`/packages/${encodeURIComponent(pkg)}/classes/${encodeURIComponent(r.classFqn)}`)}
                      >
                        {classOf(r.classFqn)}
                      </Link>
                      {pkg && <span className="mt-pk">{pkg}</span>}
                    </td>
                    {shown.map((c) => (
                      <td key={c.key} className={c.numeric ? "num" : undefined}>
                        {c.cell(r, max)}
                      </td>
                    ))}
                  </tr>
                );
              })}
              {visible.length === 0 && (
                <tr>
                  <td colSpan={shown.length + 1} className="mt-empty">
                    {all.length === 0 ? "No class metrics in this audit.json." : "No classes match this filter."}
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
        <Pager win={win} onPage={setPage} />
      </section>
    </div>
  );
}
