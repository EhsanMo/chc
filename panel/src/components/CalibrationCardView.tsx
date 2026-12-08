import type { ReactNode } from 'react'
import type { CalibrationCard } from '../types/contract.gen.js'
import { VerdictTag } from './MetricsControls.js'

interface CalibrationCardViewProps {
  card: CalibrationCard
}

function fmt(value: number | null): string {
  return value === null ? '—' : value.toFixed(3)
}

function direction(value: number | null): ReactNode {
  if (value === null) return <>—</>
  return value > 0 ? <span role="img" aria-label="higher">↑</span> : <span role="img" aria-label="lower">↓</span>
}

export default function CalibrationCardView({ card }: CalibrationCardViewProps) {
  const refused = card.status === 'REFUSED'
  const { holdout } = card

  return (
    <section aria-label="Calibration card" className={refused ? 'mt-notice refused' : 'mt-notice'}>
      <p>
        Status:{' '}
        <span className={`tag ${refused ? 'high' : 'ok'}`}>{card.status}</span>
        {refused && ' — no candidate is PREDICTIVE on this repo\'s holdout, so no pair is ranked.'}
      </p>
      <div className="scroll">
        <table className="tbl">
          <thead>
            <tr>
              <th>Candidate</th>
              <th className="num">Holdout AUC</th>
              <th>Direction</th>
              <th className="num">n</th>
              <th>Verdict</th>
              <th>Used</th>
            </tr>
          </thead>
          <tbody>
            {card.candidates.map((c) => (
              <tr key={c.name}>
                <td>{c.name}</td>
                <td className="num">{fmt(c.auc)}</td>
                <td>{direction(c.direction)}</td>
                <td className="num">{c.n ?? '—'}</td>
                <td>
                  <VerdictTag verdict={c.verdict} />
                </td>
                <td>{c.used ? 'yes' : `no (${c.reason})`}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {card.controls.length > 0 && (
        <p>
          Controls (reported, never ranked):{' '}
          {card.controls.map((c) => `${c.name} ${fmt(c.auc)} ${c.verdict}`).join(' · ')}
        </p>
      )}
      <p className="meta">
        Holdout: train {holdout.trainTransactions} / test {holdout.testTransactions} transactions,
        cut {holdout.cut}{holdout.cutTime ? ` at ${holdout.cutTime}` : ''}.
      </p>
      <p className="meta">Rule: {card.rule}</p>
      <p className="meta">Label: {card.label}</p>
    </section>
  )
}
