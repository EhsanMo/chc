import { render, screen } from '@testing-library/react'
import '@testing-library/jest-dom'
import CalibrationCardView from '../CalibrationCardView'
import type { CalibrationCard } from '../../types/contract.gen'

const card: CalibrationCard = {
  candidates: [
    { name: 'cocc', auc: 0.761, direction: 1, verdict: 'PREDICTIVE', n: 161, used: true, reason: null },
    { name: 'clientMethodCount', auc: 0.8, direction: 1, verdict: 'PREDICTIVE', n: 161, used: true, reason: null },
    { name: 'usedApiSurfaceSize', auc: 0.52, direction: 1, verdict: 'NO_SIGNAL', n: 161, used: false, reason: 'holdout verdict NO_SIGNAL' },
  ],
  controls: [{ name: 'cbo', auc: 0.41, direction: -1, verdict: 'NO_SIGNAL', n: 161 }],
  status: 'RANKED',
  rule: 'equal-weight percentile mean',
  label: 'coChangeTruth() > 0',
  holdout: { cut: 0.7, cutTime: '2020-01-01T00:00:00Z', trainTransactions: 700, testTransactions: 300 },
}

test('renders candidates, the unused reason and controls', () => {
  render(<CalibrationCardView card={card} />)
  expect(screen.getByText('RANKED')).toBeInTheDocument()
  expect(screen.getByText('0.761')).toBeInTheDocument()
  expect(screen.getByText('no (holdout verdict NO_SIGNAL)')).toBeInTheDocument()
  expect(screen.getByText(/cbo 0.410 NO_SIGNAL/)).toBeInTheDocument()
  expect(screen.getByText(/train 700 \/ test 300/)).toBeInTheDocument()
})

test('explains a refusal', () => {
  const refused: CalibrationCard = {
    ...card,
    status: 'REFUSED',
    candidates: card.candidates.map((c) => ({ ...c, auc: null, direction: null, verdict: 'INSUFFICIENT_EVIDENCE', used: false, reason: 'holdout verdict INSUFFICIENT_EVIDENCE' })),
  }
  render(<CalibrationCardView card={refused} />)
  expect(screen.getByText('REFUSED')).toBeInTheDocument()
  expect(screen.getByText(/no pair is ranked/)).toBeInTheDocument()
  expect(screen.getAllByText('—').length).toBeGreaterThan(0)
})
