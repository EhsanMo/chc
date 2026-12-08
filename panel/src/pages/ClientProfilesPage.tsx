import { useRunLink } from "../context/RunContext.js";
import { useState } from "react";
import { Link } from "react-router-dom";
import { useData } from "../context/DataContext.js";
import { packageOf } from "../lib/aggregations.js";
import { useColumnChoice, type ColumnDef } from "../lib/columnPicker.js";
import { clientProfiles, fmt3, type ClientProfile } from "../lib/classProfile.js";
import { METRICS_PAGE_SIZE, pageRows } from "../lib/metricsView.js";
import { pageWindow } from "../lib/rankingView.js";
import { ColumnPicker } from "../components/ColumnPicker.js";
import { FilterBar, Pager } from "../components/MetricsControls.js";
import { MetricsTabs } from "../components/MetricsTabs.js";

interface ClientColumn extends ColumnDef<ClientProfile> {
  cell: (p: ClientProfile) => string;
}

const idc = (key: "idc" | "idcUnweighted" | "idcShield" | "idcCounterfactual" | "idcDecoupling" | "idcAbsorbed" | "idcUsage" | "idcNet", title: string): ClientColumn => ({
  key,
  label: key,
  group: "IDC",
  numeric: true,
  title,
  value: (p) => p.idc?.[key] ?? null,
  cell: (p) => fmt3(p.idc?.[key]),
});

const sgc = (
  key: "meanGrade" | "unstableShare" | "severeShare",
  label: string,
): ClientColumn => ({
  key,
  label,
  group: "SGC stability grades",
  numeric: true,
  value: (p) => p.sgc?.[key] ?? null,
  cell: (p) => fmt3(p.sgc?.[key]),
});

/** Table column order is today's order. Clients have no sort, so `value` is only the raw value. */
const COLUMNS: ClientColumn[] = [
  {
    key: "outDegree",
    label: "Out-degree",
    numeric: true,
    title: "Number of outgoing edges of this client",
    value: (p) => p.idc?.outDegree ?? p.sgc?.outDegree ?? null,
    cell: (p) => String(p.idc?.outDegree ?? p.sgc?.outDegree ?? "—"),
  },
  idc("idc", "Volatility-weighted exposure to servers (sum of v-hat times kappa)"),
  idc("idcUnweighted", "Exposure to used servers, unweighted (kappa = 1)"),
  idc("idcShield", "Extra exposure if abstractions were replaced by concrete subtypes"),
  idc("idcCounterfactual", "Potential exposure without abstractions: idc plus shield"),
  idc("idcDecoupling", "Share of potential exposure absorbed by abstractions"),
  idc("idcAbsorbed", "Shield this class provides to its clients, summed"),
  idc("idcUsage", "idc further weighted by log of used server surface"),
  idc("idcNet", "idc scaled down by how much decoupling already absorbs"),
  {
    key: "sgcCounts",
    label: "SGC n1/n2/n3/n4/n5",
    group: "SGC stability grades",
    numeric: true,
    value: (p) => p.sgc?.counts.join("/") ?? null,
    cell: (p) => (p.sgc ? p.sgc.counts.join("/") : "—"),
  },
  sgc("meanGrade", "Mean grade"),
  sgc("unstableShare", "Unstable share"),
  sgc("severeShare", "Severe share"),
  {
    key: "maxGradeLetter",
    label: "Max grade",
    group: "SGC stability grades",
    numeric: true,
    value: (p) => p.sgc?.maxGradeLetter ?? null,
    cell: (p) => p.sgc?.maxGradeLetter ?? "—",
  },
];

const ALL_KEYS = COLUMNS.map((c) => c.key);

export function ClientProfilesPage() {
  const bundle = useData();
  const link = useRunLink();
  const choice = useColumnChoice("clients", ALL_KEYS, ALL_KEYS);
  const [filter, setFilter] = useState("");
  const [page, setPage] = useState(1);
  if (!bundle) return null;

  const profiles = clientProfiles(bundle.audit);
  const shown = COLUMNS.filter((c) => choice.isOn(c.key));

  const classes = new Set(bundle.audit.classMetrics.map((r) => r.classFqn));
  const q = filter.trim().toLowerCase();
  const fqns = Array.from(profiles.keys())
    .filter((f) => f.toLowerCase().includes(q))
    .sort();
  const win = pageWindow(fqns.length, page, METRICS_PAGE_SIZE);
  const visible = pageRows(fqns, win);

  const onFilter = (v: string) => {
    setFilter(v);
    setPage(1);
  };

  return (
    <div className="mt-stack">
      <MetricsTabs />
      <section className="panel" aria-labelledby="clients-title">
        <header>
          <div>
            <h2 id="clients-title">Client profiles</h2>
            <p>Profiles describe a client's coupling; they are not ranked and not a score.</p>
          </div>
        </header>
        <FilterBar label="Filter by client" value={filter} onChange={onFilter}>
          <ColumnPicker columns={COLUMNS} choice={choice} />
        </FilterBar>
        <div className="scroll">
          <table className="tbl">
            <thead>
              <tr>
                <th>Client</th>
                {shown.map((c) => (
                  <th key={c.key} className="num" title={c.title}>
                    {c.label}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {visible.map((fqn) => {
                const profile = profiles.get(fqn)!;
                return (
                  <tr key={fqn}>
                    <td className="mono">
                      {classes.has(fqn) ? (
                        <Link to={link(`/packages/${encodeURIComponent(packageOf(fqn))}/classes/${encodeURIComponent(fqn)}`)}>{fqn}</Link>
                      ) : (
                        fqn
                      )}
                    </td>
                    {shown.map((c) => (
                      <td key={c.key} className="num">
                        {c.cell(profile)}
                      </td>
                    ))}
                  </tr>
                );
              })}
              {visible.length === 0 && (
                <tr>
                  <td colSpan={shown.length + 1} className="mt-empty">
                    {profiles.size === 0 ? "No client profiles in this audit.json." : "No clients match this filter."}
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
