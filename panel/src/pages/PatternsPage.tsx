import { useData } from "../context/DataContext.js";
import PatternTable from "../components/PatternTable.js";
import type { PatternEffectRow } from "../types/contract.gen.js";
import { HotspotsTabs } from "./HotspotsPage.js";
import "./hotspots.css";

type Tone = "high" | "med" | "run" | "low";

/** Verdict colour: LARGE is the strongest signal, then MEDIUM, SMALL, and no evidence is grey. */
const VERDICT_TONE: Record<PatternEffectRow["verdict"], Tone> = {
  LARGE_EFFECT: "high",
  MEDIUM_EFFECT: "med",
  SMALL_EFFECT: "run",
  NO_SIGNAL: "low",
  INSUFFICIENT_EVIDENCE: "low",
};

export default function PatternsPage() {
  const bundle = useData();
  if (!bundle) return null;

  const patterns = bundle.audit.patterns;
  const effects = bundle.audit.patternEffect;

  return (
    <div className="hs-page">
      <header className="pagehead">
        <div>
          <h1>Hotspots</h1>
          <p>
            Design patterns detected in the code, and whether classes that play them couple less than comparable classes.
          </p>
        </div>
      </header>
      <HotspotsTabs />

      <div className="stack">
        <div role="note" className="notice">
          Pattern detector precision is not yet measured — informational only.
        </div>

        <section className="panel">
          <header>
            <div>
              <h3>Detected patterns</h3>
            </div>
            <span className="muted xs">{`${patterns.length} instances`}</span>
          </header>
          {patterns.length === 0 ? (
            <div className="hint">
              <p>No design patterns detected. CHC needs:</p>
              <ul>
                <li><strong>Strategy</strong>: ≥2 classes implementing the same interface</li>
                <li><strong>Observer</strong>: ≥2 observers + register + notify methods</li>
                <li><strong>Template Method</strong>: Abstract class with overridden hooks</li>
                <li><strong>Singleton</strong>: Private constructors + static accessor</li>
                <li><strong>Factory Method</strong>: Public method returning abstract type via new</li>
                <li><strong>Decorator</strong>: Extends same type as own field</li>
                <li><strong>Facade</strong>: ≥5 public delegating methods, high instability</li>
              </ul>
            </div>
          ) : (
            <PatternTable patterns={patterns} />
          )}
        </section>

        <section className="panel">
          <header>
            <div>
              <h3>Effect on coupling</h3>
              <p>
                Compares change absorption rate between classes with vs without the pattern.
                Uses Mann-Whitney U test and Cliff's δ effect size.
              </p>
            </div>
          </header>
          {effects.length === 0 ? (
            <div className="hint">No pattern effects computed (requires detected patterns + sufficient data).</div>
          ) : (
            <div className="scroll">
              <table className="tbl">
                <thead>
                  <tr>
                    <th scope="col">Pattern</th>
                    <th scope="col">Role</th>
                    <th scope="col" className="num">Pattern n</th>
                    <th scope="col" className="num">Control n</th>
                    <th scope="col" className="num">Pattern median</th>
                    <th scope="col" className="num">Control median</th>
                    <th scope="col" className="num">Cliff's δ</th>
                    <th scope="col">Verdict</th>
                  </tr>
                </thead>
                <tbody>
                  {effects.map((e, i) => (
                    <tr key={i}>
                      <td>{e.pattern}</td>
                      <td>{e.role}</td>
                      <td className="num">{e.populationN}</td>
                      <td className="num">{e.controlN}</td>
                      <td className="num">{e.popMedianAbsorption?.toFixed(3) ?? "—"}</td>
                      <td className="num">{e.ctrlMedianAbsorption?.toFixed(3) ?? "—"}</td>
                      <td className="num">{e.cliffsDelta?.toFixed(3) ?? "—"}</td>
                      <td>
                        <span className={`tag ${VERDICT_TONE[e.verdict]}`}>{e.verdict}</span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>

        <section className="panel">
          <header>
            <div>
              <h3>How to read these results</h3>
            </div>
          </header>
          <div className="pad">
            <ul>
              <li><strong>Pop Median</strong>: Median change absorption rate for classes WITH the pattern</li>
              <li><strong>Ctrl Median</strong>: Median change absorption rate for classes WITHOUT the pattern (SLOC-matched)</li>
              <li><strong>Cliff's δ</strong>: Effect size. Negative = pattern reduces absorption (good). Positive = pattern increases absorption (bad)</li>
              <li><strong>Verdict</strong>: Statistical significance of the difference</li>
            </ul>
            <p style={{ marginTop: "0.5rem" }}>
              <strong>Blast Radius Interpretation</strong>: If STRATEGY shows negative δ, it means Strategy pattern
              successfully reduces how much change propagates from server to client — lower blast radius.
            </p>
          </div>
        </section>
      </div>
    </div>
  );
}
