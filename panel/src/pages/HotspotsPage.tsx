import { useState } from "react";
import { Link, NavLink } from "react-router-dom";
import { useData } from "../context/DataContext.js";
import { useRunLink } from "../context/RunContext.js";
import HotspotTable from "../components/HotspotTable.js";
import { classOf, packageOf } from "../lib/aggregations.js";
import type { Hotspot, HotspotDigestEntry } from "../types/contract.gen.js";
import "./hotspots.css";

type Flag = Hotspot["type"];

const HOTSPOT_TYPES: Flag[] = ["UNSTABLE_INTERFACE", "MODULARITY_VIOLATION", "CROSSING", "CLIQUE", "PACKAGE_CYCLE"];

const FLAG_WORDS: Record<Flag, string> = {
  UNSTABLE_INTERFACE: "Unstable interface",
  MODULARITY_VIOLATION: "Modularity violation",
  CROSSING: "Crossing",
  CLIQUE: "Clique",
  PACKAGE_CYCLE: "Package cycle",
};

const PAGE_SIZE = 10;

const ORDER_NOTE =
  "Ordered by number of distinct hotspot types, then co-change support, then finding count. This is an ordering, not a score.";

/** Severity rule: count the distinct flags on a digest entry. 1 is Low, 2 is Medium, 3 or more is High. */
const SEVERITY_TITLE = "Severity counts distinct hotspot flags: 1 Low, 2 Medium, 3 or more High.";

function severityOf(flags: Flag[]): { label: string; tone: "high" | "med" | "low" } {
  const distinct = new Set(flags).size;
  if (distinct >= 3) return { label: "High", tone: "high" };
  if (distinct === 2) return { label: "Medium", tone: "med" };
  return { label: "Low", tone: "low" };
}

/** Text filter on the entity name, a flag key, or a flag's words. `query` is already trimmed and lower-cased. */
function matches(d: HotspotDigestEntry, query: string, flag: Flag | null): boolean {
  if (flag !== null && !d.flags.includes(flag)) return false;
  if (query === "") return true;
  return (
    d.entity.toLowerCase().includes(query) ||
    d.flags.some((f) => f.toLowerCase().includes(query) || FLAG_WORDS[f].toLowerCase().includes(query))
  );
}

/** Every other member of the hotspots that name this entity, sorted. */
function relatedMembers(hotspots: Hotspot[], entity: string): string[] {
  const members = hotspots.filter((h) => h.members.includes(entity)).flatMap((h) => h.members);
  return [...new Set(members)].filter((m) => m !== entity).sort();
}

/** Tab bar shared by the Hotspots and Patterns views. */
export function HotspotsTabs() {
  const link = useRunLink();
  const tab = ({ isActive }: { isActive: boolean }) => (isActive ? "on" : undefined);
  return (
    <nav className="tabs" aria-label="Hotspots views">
      <NavLink to={link("/hotspots")} end className={tab}>
        Hotspots
      </NavLink>
      <NavLink to={link("/hotspots/patterns")} end className={tab}>
        Patterns
      </NavLink>
    </nav>
  );
}

export function HotspotsPage() {
  const bundle = useData();
  const link = useRunLink();
  const [query, setQuery] = useState("");
  const [flag, setFlag] = useState<Flag | null>(null);
  const [page, setPage] = useState(0);
  const [picked, setPicked] = useState<string | null>(null);
  if (!bundle) return null;

  const digest = bundle.audit.hotspotDigest;
  const classes = new Set(bundle.audit.classMetrics.map((r) => r.classFqn));
  const groups = HOTSPOT_TYPES.map((type) => ({
    type,
    items: bundle.audit.hotspots.filter((h) => h.type === type),
  })).filter((g) => g.items.length > 0);
  const chipCounts = HOTSPOT_TYPES.map((type) => ({
    type,
    n: digest.filter((d) => d.flags.includes(type)).length,
  })).filter((c) => c.n > 0);

  const needle = query.trim().toLowerCase();
  const filtered = digest.filter((d) => matches(d, needle, flag));
  const pageCount = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const current = Math.min(page, pageCount - 1);
  const first = current * PAGE_SIZE;
  const shown = filtered.slice(first, first + PAGE_SIZE);
  const detail = digest.find((d) => d.entity === picked) ?? digest[0];

  function changeQuery(value: string) {
    setQuery(value);
    setPage(0);
  }

  function changeFlag(next: Flag | null) {
    setFlag(next);
    setPage(0);
  }

  return (
    <div className="hs-page">
      <header className="pagehead">
        <div>
          <h1>Hotspots</h1>
          <p>Structural risks found in the call graph. Select a row to see the classes involved.</p>
        </div>
      </header>
      <HotspotsTabs />

      <div className="stack">
        {digest.length === 0 ? (
          <section className="panel">
            <div className="hint">No hotspot digest in this audit.json.</div>
          </section>
        ) : (
          <div className="split">
            <section className="panel" aria-labelledby="ranked-title">
              <header>
                <div>
                  <h3 id="ranked-title">Ranked entities</h3>
                  <p>{ORDER_NOTE}</p>
                </div>
              </header>
              <div className="toolbar">
                <div className="field">
                  <input
                    type="text"
                    aria-label="Filter by class or type"
                    placeholder="Filter by class or type"
                    value={query}
                    onChange={(e) => changeQuery(e.target.value)}
                  />
                </div>
                <div className="chips" role="group" aria-label="Filter by type">
                  <button
                    type="button"
                    className={`chip${flag === null ? " on" : ""}`}
                    aria-pressed={flag === null}
                    onClick={() => changeFlag(null)}
                  >
                    All <i>{digest.length}</i>
                  </button>
                  {chipCounts.map((c) => (
                    <button
                      key={c.type}
                      type="button"
                      className={`chip${flag === c.type ? " on" : ""}`}
                      aria-pressed={flag === c.type}
                      onClick={() => changeFlag(c.type)}
                    >
                      {FLAG_WORDS[c.type]} <i>{c.n}</i>
                    </button>
                  ))}
                </div>
              </div>

              {filtered.length === 0 ? (
                <div className="hint">
                  <p>No hotspots match the filter.</p>
                  <button
                    type="button"
                    className="linkbtn"
                    onClick={() => {
                      changeQuery("");
                      changeFlag(null);
                    }}
                  >
                    Clear filters
                  </button>
                </div>
              ) : (
                <>
                  <div className="scroll">
                    <table className="tbl">
                      <thead>
                        <tr>
                          <th scope="col">#</th>
                          <th scope="col" title={SEVERITY_TITLE}>Severity</th>
                          <th scope="col">Type</th>
                          <th scope="col">Class</th>
                          <th scope="col" className="num">Findings</th>
                          <th scope="col" className="num">Co-change support</th>
                        </tr>
                      </thead>
                      <tbody>
                        {shown.map((d, i) => {
                          const sev = severityOf(d.flags);
                          const selected = detail?.entity === d.entity;
                          const isClass = classes.has(d.entity);
                          const pkg = packageOf(d.entity);
                          return (
                            <tr key={d.entity} className={selected ? "sel" : undefined}>
                              <td className="muted">{first + i + 1}</td>
                              <td>
                                <span className={`tag ${sev.tone}`} title={SEVERITY_TITLE}>
                                  {sev.label}
                                </span>
                              </td>
                              <td>{d.flags.map((f) => FLAG_WORDS[f]).join(", ")}</td>
                              <td>
                                <button
                                  type="button"
                                  className="rowsel"
                                  aria-pressed={selected}
                                  title={d.entity}
                                  onClick={() => setPicked(d.entity)}
                                >
                                  <span className={isClass ? "mono" : undefined}>{classOf(d.entity)}</span>
                                  {pkg && <span className="pk">{pkg}</span>}
                                </button>
                              </td>
                              <td className="num">{d.findingCount}</td>
                              <td className="num">{d.coChangeSupport ?? "—"}</td>
                            </tr>
                          );
                        })}
                      </tbody>
                    </table>
                  </div>
                  <div className="tfoot">
                    <span>{`Showing ${first + 1}–${first + shown.length} of ${filtered.length}`}</span>
                    <div className="pager">
                      <button
                        type="button"
                        className="btn"
                        disabled={current === 0}
                        onClick={() => setPage(current - 1)}
                      >
                        Previous
                      </button>
                      <button
                        type="button"
                        className="btn"
                        disabled={current >= pageCount - 1}
                        onClick={() => setPage(current + 1)}
                      >
                        Next
                      </button>
                    </div>
                  </div>
                </>
              )}
            </section>

            <aside className="panel detail" aria-label="Hotspot detail">
              {detail && (
                <>
                  <div className="pad">
                    <h3 className="fqn">{detail.entity}</h3>
                    <p className="sub">Flags: {detail.flags.map((f) => FLAG_WORDS[f]).join(", ")}</p>
                  </div>
                  <dl className="def">
                    <dt>Findings</dt>
                    <dd>{detail.findingCount}</dd>
                    <dt>Co-change support</dt>
                    <dd>{detail.coChangeSupport ?? "not measured"}</dd>
                    <dt>Structural dependents</dt>
                    <dd>{detail.structuralDependents ?? "not measured"}</dd>
                  </dl>
                  <h4>Classes in its hotspots</h4>
                  {relatedMembers(bundle.audit.hotspots, detail.entity).length === 0 ? (
                    <p className="sub">No other class shares a hotspot with this entity.</p>
                  ) : (
                    <ul className="members">
                      {relatedMembers(bundle.audit.hotspots, detail.entity).map((m) => (
                        <li key={m} title={m}>
                          <span className={classes.has(m) ? "mono" : undefined}>{classOf(m)}</span>
                          {packageOf(m) && <span className="pk">{packageOf(m)}</span>}
                        </li>
                      ))}
                    </ul>
                  )}
                  <div className="actions">
                    <Link className="btn primary" to={`${link("/graph")}?at=${classes.has(detail.entity) ? "c" : "p"}:${encodeURIComponent(detail.entity)}`}>
                      Show in graph
                    </Link>
                    {classes.has(detail.entity) && (
                      <Link
                        className="btn"
                        to={link(
                          `/packages/${encodeURIComponent(packageOf(detail.entity))}/classes/${encodeURIComponent(detail.entity)}`,
                        )}
                      >
                        Open class
                      </Link>
                    )}
                  </div>
                </>
              )}
            </aside>
          </div>
        )}

        <section className="panel">
          <header>
            <div>
              <h3>By type</h3>
            </div>
          </header>
          <div className="pad stack">
            {groups.length === 0 ? (
              <p className="muted">No hotspots in this audit.</p>
            ) : (
              groups.map((g) => (
                <section key={g.type}>
                  <h4>{`${g.type} (${g.items.length})`}</h4>
                  <div className="scroll">
                    <HotspotTable hotspots={g.items} />
                  </div>
                </section>
              ))
            )}
          </div>
        </section>
      </div>
    </div>
  );
}
