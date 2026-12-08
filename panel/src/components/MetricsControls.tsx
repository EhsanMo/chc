import type { ReactNode } from "react";
import type { Verdict } from "../types/contract.gen.js";
import { verdictTone, type SortState, type Tone } from "../lib/metricsView.js";
import type { PageWindow } from "../lib/rankingView.js";

/** A column header that sorts its table. Parent owns the state; `aria-sort` names the active column. */
export function SortHeader<K extends string>({
  label,
  sortKey,
  sort,
  onSort,
  numeric,
}: {
  label: string;
  sortKey: K;
  sort: SortState<K>;
  onSort: (key: K) => void;
  numeric?: boolean;
}) {
  const active = sort.key === sortKey;
  return (
    <th className={numeric ? "num" : undefined} aria-sort={active ? (sort.dir === "asc" ? "ascending" : "descending") : "none"}>
      <button type="button" className="mt-sort" onClick={() => onSort(sortKey)}>
        {label}
        <span aria-hidden="true" className="mt-glyph">
          {active ? (sort.dir === "asc" ? "↑" : "↓") : "↕"}
        </span>
      </button>
    </th>
  );
}

/** Track with a fill; decorative, so the printed value next to it carries the information. */
export function Bar({ pct, tone }: { pct: number; tone?: Tone }) {
  return (
    <span className="mt-bar" aria-hidden="true">
      <i className={tone ? `tone-${tone}` : undefined} style={{ width: `${pct}%` }} />
    </span>
  );
}

/** A printed value with a bar beside it. */
export function MetricBar({
  label,
  pct,
  tone,
  strong,
}: {
  label: string;
  pct: number;
  tone?: Tone;
  strong?: boolean;
}) {
  return (
    <span className="mt-cellbar">
      <span className={strong ? "mt-strong" : undefined}>{label}</span>
      <Bar pct={pct} tone={tone} />
    </span>
  );
}

export function VerdictTag({ verdict }: { verdict: Verdict | null }) {
  if (verdict === null) return <span className="muted">—</span>;
  return <span className={`tag ${verdictTone(verdict)}`}>{verdict}</span>;
}

/** Filter box on a Metrics toolbar. `children` render at the end of the row (for example a ColumnPicker). */
export function FilterBar({
  label,
  value,
  onChange,
  children,
}: {
  label: string;
  value: string;
  onChange: (v: string) => void;
  children?: ReactNode;
}) {
  return (
    <div className="toolbar">
      <label className="field">
        <input
          type="text"
          aria-label={label}
          placeholder={label}
          value={value}
          onChange={(e) => onChange(e.target.value)}
        />
      </label>
      {children && <div className="sp">{children}</div>}
    </div>
  );
}

/** Footer under a table: the row range and Previous/Next. Renders nothing when there are no rows. */
export function Pager({ win, onPage }: { win: PageWindow; onPage: (page: number) => void }) {
  if (win.total === 0) return null;
  return (
    <div className="tfoot">
      <span>{`Showing ${win.start}-${win.end} of ${win.total}`}</span>
      <div className="mt-pager">
        <button type="button" className="btn" disabled={win.page <= 1} onClick={() => onPage(win.page - 1)}>
          Previous
        </button>
        <button type="button" className="btn" disabled={win.page >= win.pageCount} onClick={() => onPage(win.page + 1)}>
          Next
        </button>
      </div>
    </div>
  );
}
