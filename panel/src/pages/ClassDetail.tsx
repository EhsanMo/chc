import { useRunLink } from "../context/RunContext.js";
import { Link, useParams } from "react-router-dom";
import { useData } from "../context/DataContext.js";
import { pairView, type PairView } from "../lib/aggregations.js";
import { useColumnChoice, type ColumnDef } from "../lib/columnPicker.js";
import { BRIAND_ROWS, EXPORT_COLUMNS, IMPORT_COLUMNS, sig } from "../lib/pairMetrics.js";
import { ColumnPicker } from "../components/ColumnPicker.js";
import { classProfile, fmt3 } from "../lib/classProfile.js";
import { graphClassHref } from "../lib/detailView.js";
import { Crumbs, KpiBand, NotFound } from "../components/DetailParts.js";
import { toNum } from "../lib/parseReport.js";
import "./detail.css";
import "./hotspots.css";

type PairColumn = ColumnDef<PairView>;

const field = (
  key: string,
  label: string,
  group: string,
  value: (p: PairView) => string | number | null,
  numeric = true,
): PairColumn => ({ key, label, group, numeric, value });

/** Table order: the defaults first, in today's order, then the rest by group. */
const COLUMNS: PairColumn[] = [
  field("score", "Score", "Ranking", (p) => p.ranking?.score ?? null),
  field("icp", "ICP", "Structure", (p) => p.icp),
  field("cocc", "CoCC", "Co-change", (p) => p.cocc),
  field("cm", "CM", "Structure", (p) => p.cm),
  field("ca", "CA", "Structure", (p) => p.ca),
  field("relationshipKind", "Relationship", "Structure", (p) => p.relationshipKind, false),
  field("pooledRank", "Pooled rank", "Ranking", (p) => p.ranking?.pooledRank ?? null),
  field("ihIcp", "ihICP", "Structure", (p) => p.ihIcp),
  field("nihIcp", "nihICP", "Structure", (p) => p.nihIcp),
  field("mm", "MM", "Structure", (p) => p.mm),
  field("mpc", "MPC", "Structure", (p) => p.mpc),
  field("dac", "DAC", "Structure", (p) => p.dac),
  field("dacPrime", "DAC'", "Structure", (p) => (p.dacPrime ? "yes" : "no"), false),
  field("clientMethodCount", "Client methods", "Structure", (p) => p.clientMethodCount),
  field("usedApiSurfaceSize", "Used API surface", "API surface", (p) => p.usedApiSurfaceSize),
  field("implAccessRatio", "Impl access ratio", "API surface", (p) => p.implAccessRatio),
  field("sumImplAlpha", "Sum impl alpha", "API surface", (p) => p.sumImplAlpha),
  field("sumIfaceAlpha", "Sum iface alpha", "API surface", (p) => p.sumIfaceAlpha),
  field("instabilityFactor", "Instability factor", "API surface", (p) => p.instabilityFactor),
  field("support", "Support", "Co-change", (p) => p.report?.support ?? null),
  field("confClientToServer", "Confidence client to server", "Co-change", (p) => p.report?.confClientToServer ?? null),
  field("lift", "Lift", "Co-change", (p) => p.report?.lift ?? null),
  field("pValue", "p-value", "Co-change", (p) => p.report?.pValue ?? null),
  ...BRIAND_ROWS.flatMap((row) => [
    ...row.import.map((f, i) => field(f, `Import ${IMPORT_COLUMNS[i]}: ${row.label}`, "Briand roll-ups", (p) => p[f])),
    ...row.export.map((f, i) => field(f, `Export ${EXPORT_COLUMNS[i]}: ${row.label}`, "Briand roll-ups", (p) => p[f])),
  ]),
];

const ALL_KEYS = COLUMNS.map((c) => c.key);
const DEFAULT_KEYS = ["score", "icp", "cocc", "cm", "ca", "relationshipKind"];

/** Ints as is, floats to four significant digits, strings (NaN, relationship names) unchanged, null as a dash. Score keeps three decimals. */
function pairCell(c: PairColumn, p: PairView): string {
  const v = c.value(p);
  if (c.key === "score" && typeof v === "number") return v.toFixed(3);
  if (v === null) return "—";
  if (typeof v === "string") return v;
  return Number.isInteger(v) ? String(v) : sig(v);
}

export function ClassDetail() {
  const { packageName, className } = useParams<{
    packageName: string;
    className: string;
  }>();
  const bundle = useData();
  const link = useRunLink();
  const choice = useColumnChoice("class-pairs", ALL_KEYS, DEFAULT_KEYS);
  const decodedPkg = decodeURIComponent(packageName ?? "");
  const decodedClass = decodeURIComponent(className ?? "");

  if (!bundle) return null;

  const classMetrics = bundle.audit.classMetrics.find((m) => m.classFqn === decodedClass);
  const pairs = pairView(bundle).filter((p) => p.client === decodedClass);
  const shown = COLUMNS.filter((c) => choice.isOn(c.key));
  const { idc, sgc, volatility } = classProfile(bundle.audit, decodedClass);
  const prior = bundle.audit.idcPrior;
  const packagePath = link(`/packages/${encodeURIComponent(decodedPkg)}`);
  const crumbs = [
    { label: "Packages", to: link("/packages") },
    { label: decodedPkg, to: packagePath },
    { label: decodedClass },
  ];

  if (!classMetrics && pairs.length === 0) {
    return (
      <div>
        <Crumbs items={crumbs} />
        <NotFound title="Class not found" backTo={packagePath} backLabel="← Back to the package" />
      </div>
    );
  }

  return (
    <div>
      <Crumbs items={crumbs} />
      <div className="pagehead">
        <div>
          <h1 className="mono dt-fq">{decodedClass}</h1>
          <p>{`${pairs.length} coupling pairs where this class is the client.`}</p>
        </div>
        <Link className="btn" to={graphClassHref(link("/graph"), decodedClass)}>
          Show in graph
        </Link>
      </div>

      {classMetrics ? (
        <KpiBand
          label="Class metrics"
          items={[
            { label: "CBO", value: classMetrics.cbo },
            { label: "RFC", value: classMetrics.rfc },
            { label: "LCOM", value: classMetrics.lcom },
            { label: "WMC", value: classMetrics.wmc },
            { label: "Ca", value: classMetrics.ca },
            { label: "Ce", value: classMetrics.ce },
            { label: "Instability", value: toNum(classMetrics.instability).toFixed(2) },
            { label: "Abstractness", value: classMetrics.abstractness.toLowerCase() },
          ]}
        />
      ) : (
        <p className="dt-note">No metrics row for this class in audit.json.</p>
      )}

      <section className="dt-profile" aria-labelledby="profile-title">
        <h2 id="profile-title" className="dt-profile-title">
          Coupling profile
        </h2>
        <div className="dt-two">
          <section className="panel" aria-labelledby="profile-idc">
            <header>
              <div>
                <h3 id="profile-idc">IDC</h3>
              </div>
            </header>
            {idc ? (
              <dl className="def">
                <dt>Out-degree</dt>
                <dd>{idc.outDegree}</dd>
                <dt>idc</dt>
                <dd>{fmt3(idc.idc)}</dd>
                <dt>idcUnweighted</dt>
                <dd>{fmt3(idc.idcUnweighted)}</dd>
                <dt>idcShield</dt>
                <dd>{fmt3(idc.idcShield)}</dd>
                <dt>idcCounterfactual</dt>
                <dd>{fmt3(idc.idcCounterfactual)}</dd>
                <dt>idcDecoupling</dt>
                <dd>{fmt3(idc.idcDecoupling)}</dd>
                <dt>idcAbsorbed (as server)</dt>
                <dd>{fmt3(idc.idcAbsorbed)}</dd>
                <dt>idcUsage</dt>
                <dd>{fmt3(idc.idcUsage)}</dd>
                <dt>idcNet</dt>
                <dd>{fmt3(idc.idcNet)}</dd>
              </dl>
            ) : (
              <p className="dt-note">No IDC row: this class appears in no dependency edge.</p>
            )}
            <p className="dt-note">{`Prior p0 ${fmt3(prior.p0)}, alpha ${fmt3(prior.alpha)} (${prior.alphaSource})`}</p>
          </section>

          <section className="panel" aria-labelledby="profile-sgc">
            <header>
              <div>
                <h3 id="profile-sgc">SGC stability grades</h3>
              </div>
            </header>
            {sgc ? (
              <dl className="def">
                <dt>Edges per grade (n1/n2/n3/n4/n5)</dt>
                <dd>{sgc.counts.join("/")}</dd>
                <dt>Mean grade</dt>
                <dd>{fmt3(sgc.meanGrade)}</dd>
                <dt>Unstable share</dt>
                <dd>{fmt3(sgc.unstableShare)}</dd>
                <dt>Severe share</dt>
                <dd>{fmt3(sgc.severeShare)}</dd>
                <dt>Max grade</dt>
                <dd>{sgc.maxGradeLetter ?? "—"}</dd>
              </dl>
            ) : (
              <p className="dt-note">No SGC row: this class appears in no dependency edge.</p>
            )}
          </section>

          <section className="panel" aria-labelledby="profile-volatility">
            <header>
              <div>
                <h3 id="profile-volatility">Interface volatility (as server)</h3>
              </div>
            </header>
            {volatility ? (
              <dl className="def">
                <dt>Interface changing</dt>
                <dd>{volatility.interfaceChanging}</dd>
                <dt>Touching</dt>
                <dd>{volatility.touching}</dd>
                <dt>vHat</dt>
                <dd>{fmt3(volatility.vHat)}</dd>
              </dl>
            ) : (
              <p className="dt-note">No volatility row: this class is not a server, or it has no change history.</p>
            )}
          </section>
        </div>
      </section>

      <section className="panel">
        <header>
          <div>
            <h3>Coupled pairs</h3>
            <p>Servers this class depends on. Select one for the pair detail.</p>
          </div>
        </header>
        <div className="toolbar">
          <div className="sp">
            <ColumnPicker columns={COLUMNS} choice={choice} />
          </div>
        </div>
        <div className="scroll">
          <table className="tbl" aria-label="Coupled pairs">
            <thead>
              <tr>
                <th>Server</th>
                {shown.map((c) => (
                  <th key={c.key} className={c.numeric ? "num" : undefined}>
                    {c.label}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {pairs.map((p) => (
                <tr key={p.server}>
                  <td className="mono dt-fq">
                    <Link
                      to={link(
                        `/packages/${encodeURIComponent(decodedPkg)}/classes/${encodeURIComponent(decodedClass)}/pairs/${encodeURIComponent(p.server)}`,
                      )}
                      className="link"
                    >
                      {p.server}
                    </Link>
                  </td>
                  {shown.map((c) => (
                    <td key={c.key} className={c.numeric ? "num" : undefined}>
                      {pairCell(c, p)}
                    </td>
                  ))}
                </tr>
              ))}
              {pairs.length === 0 && (
                <tr>
                  <td colSpan={shown.length + 1} className="dt-empty">
                    This class has no coupled pairs in this run.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
