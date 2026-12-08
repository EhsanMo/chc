import { render, screen, within } from '@testing-library/react'
import '@testing-library/jest-dom'
import { MemoryRouter } from 'react-router-dom'
import { DataContext } from '../../context/DataContext'
import PatternsPage from '../PatternsPage'
import { makeAudit, makeBundle } from '../../lib/__tests__/fixtures'

function renderPage(audit: ReturnType<typeof makeAudit>) {
  return render(
    <DataContext.Provider value={makeBundle({ audit })}>
      <MemoryRouter initialEntries={['/hotspots/patterns']}>
        <PatternsPage />
      </MemoryRouter>
    </DataContext.Provider>,
  )
}

test('shows the precision banner and one row per pattern role and class', () => {
  renderPage(makeAudit({
    patterns: [{ type: 'OBSERVER', roles: { SUBJECT: ['com.example.Subject'], OBSERVER_IFACE: ['com.example.A', 'com.example.B'] } }],
  }))
  expect(screen.getByRole('note')).toHaveTextContent('Pattern detector precision is not yet measured — informational only.')
  const rows = within(screen.getByRole('table')).getAllByRole('row').slice(1)
  expect(rows).toHaveLength(3)
  expect(within(rows[0]!).getByText('OBSERVER')).toBeInTheDocument()
  expect(within(rows[0]!).getByText('SUBJECT')).toBeInTheDocument()
  expect(screen.getByTitle('com.example.Subject')).toBeInTheDocument()
  expect(screen.getByTitle('com.example.B')).toBeInTheDocument()
})

test('shows the empty state with the detector list when no patterns are detected', () => {
  renderPage(makeAudit())
  expect(screen.getByText('No design patterns detected. CHC needs:')).toBeInTheDocument()
  expect(screen.getByText('No pattern effects computed (requires detected patterns + sufficient data).')).toBeInTheDocument()
})

test('renders pattern effects from patternEffect with right-aligned numbers and a verdict tag', () => {
  renderPage(makeAudit({
    patternEffect: [{
      pattern: 'STRATEGY', role: 'CONCRETE_STRATEGY', populationN: 12, controlN: 30,
      popMedianAbsorption: 0.25, popIqrAbsorption: null, ctrlMedianAbsorption: 0.5, ctrlIqrAbsorption: null,
      mannWhitneyU: null, cliffsDelta: -0.4, verdict: 'MEDIUM_EFFECT',
    }],
  }))
  expect(screen.getByText('MEDIUM_EFFECT')).toHaveClass('tag', 'med')
  expect(screen.getByText('-0.400')).toHaveClass('num')
  expect(screen.getByText('0.250')).toBeInTheDocument()
  expect(screen.getByText('12')).toBeInTheDocument()
})

test('the tab bar marks Patterns current and links back to Hotspots', () => {
  renderPage(makeAudit())
  const tabs = screen.getByRole('navigation', { name: 'Hotspots views' })
  expect(within(tabs).getByRole('link', { name: 'Patterns' })).toHaveAttribute('aria-current', 'page')
  expect(within(tabs).getByRole('link', { name: 'Hotspots' })).toHaveAttribute('href', '/hotspots')
})
