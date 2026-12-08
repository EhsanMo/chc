import { useRunLink } from "../context/RunContext.js";
import { Link, useParams } from "react-router-dom";
import { useData } from "../context/DataContext.js";
import { pairView, rollupByClass, rollupByPackage } from "../lib/aggregations.js";
import { sortBy } from "../lib/detailView.js";
import { Crumbs, KpiBand, NotFound } from "../components/DetailParts.js";
import "./detail.css";

export function PackageDetail() {
  const { packageName } = useParams<{ packageName: string }>();
  const bundle = useData();
  const link = useRunLink();
  const decoded = decodeURIComponent(packageName ?? "");
  if (!bundle) return null;

  const pairs = pairView(bundle);
  const pkg = rollupByPackage(pairs).get(decoded);
  const packagesPath = link("/packages");

  if (!pkg) {
    return (
      <div>
        <Crumbs items={[{ label: "Packages", to: packagesPath }, { label: decoded }]} />
        <NotFound title="Package not found" backTo={packagesPath} backLabel="← Back to Packages" />
      </div>
    );
  }

  const classes = sortBy(Array.from(rollupByClass(pairs, decoded).values()), (r) => r.totalPairs, "desc");

  return (
    <div>
      <Crumbs items={[{ label: "Packages", to: packagesPath }, { label: decoded }]} />
      <div className="pagehead">
        <div>
          <h1 className="mono dt-fq">{decoded}</h1>
          <p>{`${classes.length} classes with coupling pairs. Select a class for its pairs.`}</p>
        </div>
      </div>
      <KpiBand
        label="Package totals"
        items={[
          { label: "Classes", value: classes.length },
          { label: "Pairs", value: pkg.totalPairs },
          { label: "Uses", value: pkg.totalUses },
          { label: "Avg ICP", value: pkg.avgIcp.toFixed(2) },
          { label: "Avg CoCC", value: pkg.avgCocc.toFixed(2) },
        ]}
      />
      <section className="panel">
        <div className="scroll">
          <table className="tbl" aria-label="Classes in this package">
            <thead>
              <tr>
                <th>Class</th>
                <th className="num">Pairs</th>
                <th className="num">Uses</th>
                <th className="num">Avg ICP</th>
                <th className="num">Avg CoCC</th>
              </tr>
            </thead>
            <tbody>
              {classes.map((r) => (
                <tr key={r.classFqn}>
                  <td className="mono dt-fq">
                    <Link
                      to={link(`/packages/${encodeURIComponent(decoded)}/classes/${encodeURIComponent(r.classFqn)}`)}
                      className="link"
                    >
                      {r.classFqn}
                    </Link>
                  </td>
                  <td className="num">{r.totalPairs}</td>
                  <td className="num">{r.totalUses}</td>
                  <td className="num">{r.avgIcp.toFixed(2)}</td>
                  <td className="num">{r.avgCocc.toFixed(2)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
