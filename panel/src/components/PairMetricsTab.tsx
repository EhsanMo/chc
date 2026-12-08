import type { PairView } from "../lib/aggregations.js";
import { BRIAND_ROWS, EXPORT_COLUMNS, IMPORT_COLUMNS, sig, type BriandField } from "../lib/pairMetrics.js";
import { toNum } from "../lib/parseReport.js";
import "../pages/pairmetrics.css";

function BriandCell({ pair, field, first }: { pair: PairView; field: BriandField; first?: boolean }) {
  return (
    <td className={first ? "num pm-edge" : "num"} title={field}>
      <span>{pair[field]}</span>
    </td>
  );
}

/** Metrics tab on the pair page: Briand roll-ups, pair structure and Hitz–Montazeri quantities, all read from the pair. */
export function PairMetricsTab({ pair }: { pair: PairView }) {
  return (
    <div className="pm">
      <section className="panel">
        <header>
          <h3>Briand coupling roll-ups</h3>
        </header>
        <div className="scroll">
        <table className="tbl pm-briand">
          <thead>
            <tr>
              <th scope="col" rowSpan={2}>
                Interaction
              </th>
              <th scope="colgroup" colSpan={3}>
                Import (client side)
              </th>
              <th scope="colgroup" colSpan={3} className="pm-edge">
                Export (server side)
              </th>
            </tr>
            <tr>
              {IMPORT_COLUMNS.map((c) => (
                <th key={`i-${c}`} scope="col" className="num">
                  {c}
                </th>
              ))}
              {EXPORT_COLUMNS.map((c, i) => (
                <th key={`e-${c}`} scope="col" className={i === 0 ? "num pm-edge" : "num"}>
                  {c}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {BRIAND_ROWS.map((row) => (
              <tr key={row.label}>
                <th scope="row">{row.label}</th>
                {row.import.map((f) => (
                  <BriandCell key={f} pair={pair} field={f} />
                ))}
                {row.export.map((f, i) => (
                  <BriandCell key={f} pair={pair} field={f} first={i === 0} />
                ))}
              </tr>
            ))}
          </tbody>
        </table>
        </div>
        <p className="pm-note">Briand, Daly and Wüst coupling framework. Field names are shown on hover.</p>
      </section>

      <div className="dt-two">
        <section className="panel">
          <header>
            <h3>Pair structure</h3>
          </header>
          <dl className="def">
            <dt>ICP</dt>
            <dd>{pair.icp}</dd>
            <dt>IH-ICP</dt>
            <dd>{pair.ihIcp}</dd>
            <dt>NIH-ICP</dt>
            <dd>{pair.nihIcp}</dd>
            <dt>CA</dt>
            <dd>{pair.ca}</dd>
            <dt>CM</dt>
            <dd>{pair.cm}</dd>
            <dt>MM</dt>
            <dd>{pair.mm}</dd>
            <dt>MPC</dt>
            <dd>{pair.mpc}</dd>
            <dt>DAC</dt>
            <dd>{pair.dac}</dd>
            <dt>DAC&apos;</dt>
            <dd>{pair.dacPrime ? "yes" : "no"}</dd>
            <dt>clientMethodCount</dt>
            <dd>{pair.clientMethodCount}</dd>
            <dt>dependencyKinds</dt>
            <dd>{pair.dependencyKinds.join(", ") || "—"}</dd>
          </dl>
        </section>

        <section className="panel">
          <header>
            <h3>Hitz–Montazeri quantities</h3>
          </header>
          <dl className="def">
            <dt>usedApiSurfaceSize</dt>
            <dd>{pair.usedApiSurfaceSize}</dd>
            <dt>implAccessRatio</dt>
            <dd>{sig(toNum(pair.implAccessRatio))}</dd>
            <dt>sumImplAlpha</dt>
            <dd>{sig(toNum(pair.sumImplAlpha))}</dd>
            <dt>sumIfaceAlpha</dt>
            <dd>{sig(toNum(pair.sumIfaceAlpha))}</dd>
            <dt>instabilityFactor</dt>
            <dd>{sig(toNum(pair.instabilityFactor))}</dd>
          </dl>
          <p className="pm-note">CDBC is computed by the analyzer but not written to graph.jsonl, so it is not shown here.</p>
        </section>
      </div>
    </div>
  );
}
