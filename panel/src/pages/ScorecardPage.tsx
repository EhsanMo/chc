import { useData } from '../context/DataContext'
import CalibrationCardView from '../components/CalibrationCardView'
import { MetricBar, VerdictTag } from '../components/MetricsControls'
import { MetricsTabs } from '../components/MetricsTabs'
import { chanceBarPct } from '../lib/metricsView'
import type { ScorecardEntry } from '../types/contract.gen'

function fmt(value: number | null): string {
  return value === null ? '—' : value.toFixed(3)
}

function ScorecardTable({ rows, empty }: { rows: ScorecardEntry[]; empty: string }) {
  if (rows.length === 0) return <div className="hint">{empty}</div>
  return (
    <div className="scroll">
      <table className="tbl">
        <thead>
          <tr>
            <th>Predictor</th>
            <th className="num">n</th>
            <th className="num">Rho</th>
            <th className="num">AUC</th>
            <th>Direction</th>
            <th className="num">AUC after SLOC</th>
            <th>Verdict</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((entry) => (
            <tr key={entry.name}>
              <td>{entry.name}</td>
              <td className="num">{entry.n}</td>
              <td className="num">{fmt(entry.rho)}</td>
              <td className="num">
                <MetricBar label={fmt(entry.auc)} pct={chanceBarPct(entry.auc)} />
              </td>
              <td>
                {entry.direction > 0 ? (
                  <span role="img" aria-label="higher">↑ higher</span>
                ) : (
                  <span role="img" aria-label="lower">↓ lower</span>
                )}
              </td>
              <td className="num">{fmt(entry.aucGivenSloc)}</td>
              <td>
                <VerdictTag verdict={entry.verdict} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

export default function ScorecardPage() {
  const bundle = useData()
  if (!bundle) return null

  const { scorecard, scorecardHoldout, calibrationCard } = bundle.audit

  return (
    <div className="mt-stack">
      <MetricsTabs />

      <section aria-labelledby="calibrated-title" className="mt-stack">
        <h2 id="calibrated-title">Calibrated ranking</h2>
        {calibrationCard ? (
          <CalibrationCardView card={calibrationCard} />
        ) : (
          <div className="hint">
            This audit.json has no calibration card; re-run a current <code>chc audit</code> to get one.
          </div>
        )}
      </section>

      <section className="panel" aria-labelledby="scorecard-title">
        <header>
          <div>
            <h2 id="scorecard-title">Predictor scorecard</h2>
            <p>How well each measure tracks change proneness, scored on the same history it was fitted on (in-sample).</p>
          </div>
        </header>
        <ScorecardTable rows={scorecard} empty="No predictor scorecard in this audit.json." />
        {scorecard.length > 0 && (
          <div className="tfoot">
            <span>The AUC bar starts at 0.50, which is chance.</span>
          </div>
        )}
      </section>

      <section className="panel" aria-labelledby="holdout-title">
        <header>
          <div>
            <h2 id="holdout-title">Temporal holdout</h2>
            <p>The same measures scored on the test transactions after the holdout cut, which the ranking was not fitted on.</p>
          </div>
        </header>
        <ScorecardTable rows={scorecardHoldout} empty="No temporal-holdout scorecard in this audit.json." />
        {scorecardHoldout.length > 0 && (
          <div className="tfoot">
            <span>The AUC bar starts at 0.50, which is chance.</span>
          </div>
        )}
      </section>
    </div>
  )
}
