import { Fragment, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { useRunLink } from "../context/RunContext.js";
import { useData } from "../context/DataContext.js";
import { classOf, packageOf } from "../lib/aggregations.js";
import { useColumnChoice } from "../lib/columnPicker.js";
import { pairPath } from "../lib/overviewModel.js";
import {
  ALWAYS_SHOWN,
  PAGE_SIZE,
  RANKING_DEFAULT_KEYS,
  filterRows,
  maxScore,
  metricCellText,
  packagesOf,
  pageWindow,
  parseMinScore,
  rankingColumns,
  scoreBarPct,
  sortRows,
  toCsv,
  type RankingColumn,
  type SortDir,
  type SortKey,
} from "../lib/rankingView.js";
import { ColumnPicker } from "../components/ColumnPicker.js";
import type { RankingRow } from "../types/contract.gen.js";
import "./ranking.css";

/** Short class name as the link, package underneath in muted text; the full FQN is the link title. */
function FqnLink({ fqn, to }: { fqn: string; to: string }) {
  return (
    <>
      <Link to={to} title={fqn} className="link mono">
        {classOf(fqn)}
      </Link>
      <div className="muted xs rk-pkg">{packageOf(fqn)}</div>
    </>
  );
}

/** Up and down triangles; the active direction is solid, the other one faded. */
function SortGlyph({ dir }: { dir: SortDir | null }) {
  const up = dir === null ? 0.4 : dir === "asc" ? 1 : 0.25;
  const down = dir === null ? 0.4 : dir === "desc" ? 1 : 0.25;
  return (
    <svg width="10" height="12" viewBox="0 0 10 12" aria-hidden="true" focusable="false">
      <path d="M5 0 L10 5 L0 5 Z" fill="currentColor" opacity={up} />
      <path d="M5 12 L0 7 L10 7 Z" fill="currentColor" opacity={down} />
    </svg>
  );
}

function PageHead({ status }: { status: "RANKED" | "REFUSED" | null }) {
  return (
    <div className="pagehead">
      <div>
        <h1>Ranking</h1>
        <p>Class pairs ordered by how likely they are to change together, calibrated against commit history.</p>
      </div>
      {status === "RANKED" && <span className="tag ok">Calibrated</span>}
      {status === "REFUSED" && <span className="tag high">Refused</span>}
    </div>
  );
}

export function RankingPage() {
  const bundle = useData();
  const link = useRunLink();
  const [text, setText] = useState("");
  const [minRaw, setMinRaw] = useState("");
  const [pkg, setPkg] = useState("");
  const [sort, setSort] = useState<{ key: SortKey; dir: SortDir }>({ key: "rank", dir: "asc" });
  const [page, setPage] = useState(1);
  // Called before the early returns below so the hook order holds; metric columns depend on the rows.
  const columns = useMemo(() => rankingColumns(bundle?.ranking?.rows ?? []), [bundle?.ranking?.rows]);
  const choice = useColumnChoice(
    "ranking",
    columns.filter((c) => !ALWAYS_SHOWN.includes(c.key)).map((c) => c.key),
    RANKING_DEFAULT_KEYS,
  );
  if (!bundle) return null;

  const ranking = bundle.ranking;
  if (!ranking) {
    return (
      <div>
        <PageHead status={null} />
        <div className="panel">
          <div className="empty">
            <p>ranking.json was not provided</p>
          </div>
        </div>
      </div>
    );
  }

  if (ranking.status === "REFUSED") {
    const card = bundle.audit.calibrationCard;
    return (
      <div>
        <PageHead status="REFUSED" />
        <section className="rk-notice" aria-labelledby="rk-refused-title">
          <h2 id="rk-refused-title">Ranking refused</h2>
          <p>{card?.rule}</p>
          <ul>
            {card?.candidates
              .filter((c) => c.reason !== null)
              .map((c) => (
                <li key={c.name}>
                  <strong>{c.name}</strong>: {c.reason}
                </li>
              ))}
          </ul>
        </section>
      </div>
    );
  }

  const filtered = filterRows(ranking.rows, { text, minScore: parseMinScore(minRaw), pkg });
  // A sort on a hidden column falls back to rank, ascending.
  const sortShown = ALWAYS_SHOWN.includes(sort.key) || choice.isOn(sort.key);
  const eff: { key: SortKey; dir: SortDir } = sortShown ? sort : { key: "rank", dir: "asc" };
  const sorted = sortRows(filtered, eff.key, eff.dir);
  const win = pageWindow(sorted.length, page, PAGE_SIZE);
  const visible = sorted.slice((win.page - 1) * PAGE_SIZE, win.page * PAGE_SIZE);
  const max = maxScore(ranking.rows);
  const packages = packagesOf(ranking.rows);
  const shown = columns.filter((c) => ALWAYS_SHOWN.includes(c.key) || choice.isOn(c.key));

  /** Filters reset to the first page; a page that no longer exists is clamped by pageWindow. */
  const onFilterChange = (apply: () => void) => {
    apply();
    setPage(1);
  };

  const onSort = (key: SortKey) =>
    setSort(eff.key === key ? { key, dir: eff.dir === "asc" ? "desc" : "asc" } : { key, dir: "asc" });

  const sortHeader = (label: string, key: SortKey, className?: string, title?: string) => {
    const active = eff.key === key;
    return (
      <th
        className={className}
        title={title}
        aria-sort={active ? (eff.dir === "asc" ? "ascending" : "descending") : "none"}
      >
        <button type="button" className="rk-sort" onClick={() => onSort(key)}>
          {label}
          <SortGlyph dir={active ? eff.dir : null} />
        </button>
      </th>
    );
  };

  /** Header for one shown column: the four sortable ones keep their sort button, the rest are plain. */
  const headerFor = (c: RankingColumn) => {
    switch (c.key) {
      case "rank":
        return sortHeader("Rank", "rank", "num", ranking.rankLabels.pooledRank);
      case "client":
        return sortHeader("Client", "client");
      case "server":
        return sortHeader("Server", "server");
      case "score":
        return sortHeader("Score", "score", "num");
      case "withinClientRank":
        return (
          <th className="num" title={ranking.rankLabels.withinClientRank}>
            Within-client rank
          </th>
        );
      default:
        return <th className={c.numeric ? "num" : undefined}>{c.label}</th>;
    }
  };

  const cellFor = (key: string, r: RankingRow, detailTo: string) => {
    switch (key) {
      case "rank":
        return <td className="num">{r.pooledRank}</td>;
      case "client":
        return (
          <td className="rk-fqn">
            <FqnLink fqn={r.client} to={detailTo} />
          </td>
        );
      case "server":
        return (
          <td className="rk-fqn">
            <FqnLink fqn={r.server} to={detailTo} />
          </td>
        );
      case "score":
        return (
          <td className="num">
            <div className="rk-score">
              <span>{r.score === null ? "—" : r.score.toFixed(3)}</span>
              <span className="rk-bar" aria-hidden="true">
                <i style={{ width: `${scoreBarPct(r.score, max)}%` }} />
              </span>
            </div>
          </td>
        );
      case "withinClientRank":
        return <td className="num">{r.withinClientRank}</td>;
      case "clientPairs":
        return <td className="num">{r.clientPairs}</td>;
      default:
        return <td className="num">{metricCellText(r, key)}</td>;
    }
  };

  const exportCsv = () => {
    const url = URL.createObjectURL(new Blob([toCsv(sorted)], { type: "text/csv;charset=utf-8" }));
    const a = document.createElement("a");
    a.href = url;
    a.download = "ranking.csv";
    document.body.append(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 0);
  };

  return (
    <div>
      <PageHead status="RANKED" />
      <section className="panel">
        <dl className="rk-labels">
          <dt>Pooled rank</dt>
          <dd>{ranking.rankLabels.pooledRank}</dd>
          <dt>Within-client rank</dt>
          <dd>{ranking.rankLabels.withinClientRank}</dd>
        </dl>
        <p className="rk-metrics">
          Used metrics: {ranking.usedMetrics.join(", ") || "—"}
          <br />
          Client-level metrics: {ranking.clientLevelMetrics.join(", ") || "—"}
        </p>
        <div className="toolbar">
          <div className="field">
            <input
              type="text"
              aria-label="Filter by client or server"
              placeholder="Filter by client or server"
              value={text}
              onChange={(e) => onFilterChange(() => setText(e.target.value))}
            />
          </div>
          <label className="field rk-min">
            Min score
            <input
              type="number"
              min="0"
              step="0.01"
              value={minRaw}
              onChange={(e) => onFilterChange(() => setMinRaw(e.target.value))}
            />
          </label>
          <select
            className="btn rk-pkgsel"
            aria-label="Package"
            value={pkg}
            onChange={(e) => onFilterChange(() => setPkg(e.target.value))}
          >
            <option value="">All packages</option>
            {packages.map((p) => (
              <option key={p} value={p}>
                {p}
              </option>
            ))}
          </select>
          <span className="muted xs">{`${sorted.length} of ${ranking.rows.length} pairs`}</span>
          <span className="sp">
            <span className="rk-actions">
              <ColumnPicker columns={columns.filter((c) => !ALWAYS_SHOWN.includes(c.key))} choice={choice} />
              <button type="button" className="btn" onClick={exportCsv} disabled={sorted.length === 0}>
                Export CSV
              </button>
            </span>
          </span>
        </div>
        <div className="scroll">
          <table className="tbl" aria-label="Ranked class pairs">
            <thead>
              <tr>
                {shown.map((c) => (
                  <Fragment key={c.key}>{headerFor(c)}</Fragment>
                ))}
              </tr>
            </thead>
            <tbody>
              {visible.map((r) => {
                const detailTo = link(pairPath(r.client, r.server));
                return (
                  <tr key={`${r.client}\t${r.server}`}>
                    {shown.map((c) => (
                      <Fragment key={c.key}>{cellFor(c.key, r, detailTo)}</Fragment>
                    ))}
                  </tr>
                );
              })}
              {visible.length === 0 && (
                <tr>
                  <td colSpan={shown.length} className="rk-empty">
                    {ranking.rows.length === 0 ? "No pairs were ranked." : "No pairs match these filters."}
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
        <div className="tfoot">
          <span>{`Showing ${win.start}-${win.end} of ${sorted.length}`}</span>
          <div className="rk-pager">
            <button
              type="button"
              className="btn"
              disabled={win.page <= 1}
              onClick={() => setPage(win.page - 1)}
            >
              Previous
            </button>
            <button
              type="button"
              className="btn"
              disabled={win.page >= win.pageCount}
              onClick={() => setPage(win.page + 1)}
            >
              Next
            </button>
          </div>
        </div>
      </section>
    </div>
  );
}
