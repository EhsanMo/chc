import { Fragment, type CSSProperties, type ReactNode } from "react";
import { Link } from "react-router-dom";

export interface Crumb {
  label: string;
  /** Omitted for the current page, which is shown as plain text. */
  to?: string;
}

export function Crumbs({ items }: { items: Crumb[] }) {
  return (
    <nav className="crumbs dt-crumbs" aria-label="Breadcrumb">
      {items.map((c, i) => (
        <Fragment key={`${i}-${c.label}`}>
          {i > 0 && (
            <span aria-hidden="true" className="dt-sep">
              /
            </span>
          )}
          {c.to ? <Link to={c.to}>{c.label}</Link> : <span className="here" aria-current="page">{c.label}</span>}
        </Fragment>
      ))}
    </nav>
  );
}

export interface Kpi {
  label: string;
  value: ReactNode;
  /** Optional line under the value, such as a rank out of a total. */
  sub?: ReactNode;
}

/** Uses the overview KPI classes; more than five items wrap into four columns. */
export function KpiBand({ label, items }: { label: string; items: Kpi[] }) {
  const cols = items.length > 5 ? 4 : items.length;
  return (
    <section className="panel ov-kpis dt-kpis" aria-label={label} style={{ "--kpi-cols": cols } as CSSProperties}>
      {items.map((k, i) => {
        const cls = ["ov-kpi", i % cols === 0 ? "dt-kpi-start" : "", i >= cols ? "dt-kpi-wrapped" : ""].join(" ");
        return (
          <div className={cls} key={k.label}>
            <div className="ov-kpi-l">{k.label}</div>
            <div className="ov-kpi-v">{k.value}</div>
            {k.sub !== undefined && <div className="ov-kpi-s">{k.sub}</div>}
          </div>
        );
      })}
    </section>
  );
}

/** Shown in place of a detail page when the URL names nothing in the loaded run. */
export function NotFound({ title, backTo, backLabel }: { title: string; backTo: string; backLabel: string }) {
  return (
    <section className="panel">
      <div className="empty">
        <h1>{title}</h1>
        <p>It is not in the loaded run. Go back and pick an entry that exists.</p>
        <Link to={backTo} className="link">
          {backLabel}
        </Link>
      </div>
    </section>
  );
}
