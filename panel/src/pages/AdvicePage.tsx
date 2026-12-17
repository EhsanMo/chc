import { useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { useData } from "../context/DataContext.js";
import { useRunLink } from "../context/RunContext.js";
import { classOf, packageOf } from "../lib/aggregations.js";
import type { AdviceCard, AdviceEvidence } from "../types/contract.gen.js";
import "./advice.css";

/** Cards shown before the "Show all" button. */
const FIRST_CARDS = 25;

type Confidence = "all" | "high" | "medium+";

const CONFIDENCE_OPTIONS: { value: Confidence; label: string }[] = [
  { value: "all", label: "Any confidence" },
  { value: "high", label: "High only" },
  { value: "medium+", label: "Medium or higher" },
];

/** Evidence keys in display order; each is shown only when the card has a value for it. */
const EVIDENCE_KEYS = ["cbo", "rfc", "lcom", "wmc", "ca", "ce", "publicApiSurface", "vHat", "idcNet", "outDegree"] as const;

/** Short class name as the link, package underneath in muted text; the full FQN is the link title. */
function FqnLink({ fqn, to }: { fqn: string; to: string }) {
  return (
    <>
      <Link to={to} title={fqn} className="link mono">
        {classOf(fqn)}
      </Link>
      <div className="muted xs adv-pkg">{packageOf(fqn)}</div>
    </>
  );
}

/** A package card shows the full package name as the link, with no class split. */
function PackageLink({ name, to }: { name: string; to: string }) {
  return (
    <Link to={to} title={name} className="link mono">
      {name}
    </Link>
  );
}

function ConfidenceTag({ confidence }: { confidence: AdviceCard["confidence"] }) {
  const cls = confidence === "high" ? "ok" : confidence === "medium" ? "med" : "low";
  return <span className={`tag ${cls}`}>{confidence}</span>;
}

function formatEvidence(key: (typeof EVIDENCE_KEYS)[number], value: number, evidence: AdviceEvidence): string {
  const shown = key === "vHat" ? value.toFixed(2) : Number.isInteger(value) ? String(value) : value.toFixed(2);
  const pct = evidence.percentiles[key];
  return pct === undefined ? `${key} ${shown}` : `${key} ${shown} (p${Math.round(pct * 100)})`;
}

function Card({ card, rank, to }: { card: AdviceCard; rank: number; to: string }) {
  const { evidence, balance } = card;
  const numbers = EVIDENCE_KEYS.flatMap((key) => {
    const value = evidence[key];
    return value === null ? [] : [{ key, text: formatEvidence(key, value, evidence) }];
  });
  return (
    <li className="adv-card">
      <span className="adv-rank num">{rank}</span>
      <div className="adv-main">
        <div className="adv-head">
          {card.kind === "package" ? <PackageLink name={card.entity} to={to} /> : <FqnLink fqn={card.entity} to={to} />}
          <ConfidenceTag confidence={card.confidence} />
        </div>
        <ul className="adv-diags">
          {card.diagnoses.map((d) => (
            <li key={d.code}>
              <span className="tag run mono">{d.code}</span>
              <span>{d.move}</span>
            </li>
          ))}
        </ul>
        {card.hotspotFlags.length > 0 && (
          <div className="chips adv-flags">
            {card.hotspotFlags.map((flag) => (
              <span key={flag} className="tag low">
                {flag}
              </span>
            ))}
          </div>
        )}
        <p className="adv-balance mono">
          {`strength ${balance.strength.toFixed(2)} × volatility ${balance.volatility.toFixed(2)} × distance ${balance.distance.toFixed(2)} = ${balance.score.toFixed(3)}`}
        </p>
        {numbers.length > 0 && (
          <ul className="adv-evidence mono" aria-label="Evidence">
            {numbers.map((n) => (
              <li key={n.key}>{n.text}</li>
            ))}
          </ul>
        )}
      </div>
    </li>
  );
}

export default function AdvicePage() {
  const bundle = useData();
  const link = useRunLink();
  const [codes, setCodes] = useState<string[]>([]);
  const [confidence, setConfidence] = useState<Confidence>("all");
  const [showAll, setShowAll] = useState(false);
  const cards = useMemo(() => bundle?.advice?.cards ?? [], [bundle?.advice]);

  // Count of cards per diagnosis code, across every card (not only the filtered ones).
  const codeCounts = useMemo(() => {
    const counts = new Map<string, number>();
    for (const card of cards) {
      for (const d of new Set(card.diagnoses.map((x) => x.code))) counts.set(d, (counts.get(d) ?? 0) + 1);
    }
    return [...counts.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]));
  }, [cards]);

  if (!bundle) return null;
  const advice = bundle.advice;

  if (advice === null) {
    return (
      <div>
        <div className="pagehead">
          <div>
            <h1>Advice</h1>
          </div>
        </div>
        <section className="panel" aria-label="Advice">
          <div className="empty" role="status">
            <p>No advice for this run.</p>
            <p className="xs">
              This run has no advice.json. For local files, add the advice.json written by <code>chc advise</code>.
            </p>
          </div>
        </section>
      </div>
    );
  }

  const matches = (card: AdviceCard) =>
    (codes.length === 0 || card.diagnoses.some((d) => codes.includes(d.code))) &&
    (confidence === "all" || (confidence === "high" ? card.confidence === "high" : card.confidence !== "low"));
  // Rank numbers come from the full list, so a filtered view keeps each card's real position.
  const ranked = cards.map((card, i) => ({ card, rank: i + 1 })).filter((r) => matches(r.card));
  const shown = showAll ? ranked : ranked.slice(0, FIRST_CARDS);

  const toggleCode = (code: string) =>
    setCodes((prev) => (prev.includes(code) ? prev.filter((c) => c !== code) : [...prev, code]));

  return (
    <div className="stack">
      <div className="pagehead">
        <div>
          <h1>Advice</h1>
          <p>Ranked refactoring suggestions: strongest, most volatile, most cross-package coupling first.</p>
          <p className="xs">
            {`${advice.predictiveMetrics.length} ${advice.predictiveMetrics.length === 1 ? "metric" : "metrics"} predicted change in the temporal holdout`}
          </p>
        </div>
        <span className="tag run">{`${cards.length} ${cards.length === 1 ? "card" : "cards"}`}</span>
      </div>

      <section className="panel" aria-label="Advice cards">
        <div className="toolbar">
          <div className="chips" role="group" aria-label="Filter by diagnosis">
            {codeCounts.map(([code, count]) => {
              const on = codes.includes(code);
              return (
                <button
                  key={code}
                  type="button"
                  className={`chip mono${on ? " on" : ""}`}
                  aria-pressed={on}
                  onClick={() => toggleCode(code)}
                >
                  {code} <i>{count}</i>
                </button>
              );
            })}
          </div>
          <select
            className="btn"
            aria-label="Confidence"
            value={confidence}
            onChange={(e) => setConfidence(e.target.value as Confidence)}
          >
            {CONFIDENCE_OPTIONS.map((o) => (
              <option key={o.value} value={o.value}>
                {o.label}
              </option>
            ))}
          </select>
        </div>

        {ranked.length === 0 ? (
          <div className="hint">{cards.length === 0 ? "No refactoring advice for this run." : "No cards match these filters."}</div>
        ) : (
          <ol className="adv-list">
            {shown.map((r) => (
              <Card
                key={r.card.entity}
                card={r.card}
                rank={r.rank}
                to={link(
                  r.card.kind === "package"
                    ? `/packages/${encodeURIComponent(r.card.entity)}`
                    : `/packages/${encodeURIComponent(packageOf(r.card.entity))}/classes/${encodeURIComponent(r.card.entity)}`,
                )}
              />
            ))}
          </ol>
        )}

        {!showAll && ranked.length > FIRST_CARDS && (
          <div className="tfoot">
            <span>{`Showing ${FIRST_CARDS} of ${ranked.length}`}</span>
            <button type="button" className="btn" onClick={() => setShowAll(true)}>
              {`Show all ${ranked.length}`}
            </button>
          </div>
        )}
      </section>
    </div>
  );
}
