import { act, fireEvent, render, screen, within } from '@testing-library/react'
import '@testing-library/jest-dom'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import Repositories from '../Repositories'
import type { JobListState } from '../../lib/useJobs'
import type { Job, JobStatus } from '../../services/api'
import { makeAudit, makeReport } from '../../lib/__tests__/fixtures'

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

function job(id: string, source: string, status: JobStatus, finishedAt: string, error: string | null = null): Job {
  return { id, source, status, error, createdAt: finishedAt, finishedAt }
}

/** Summaries by job id: audit and report of a DONE job. `'fail'` answers 500 for that job. */
type Summaries = Record<string, { factor: number; commits: number } | 'fail'>

/** A fake chc serve for summaries; POST /api/jobs answers `newJobId`, or 429 for a refused source. */
function server(summaries: Summaries, newJobId = 'new-1') {
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input)
    const method = init?.method ?? 'GET'
    if (method === 'POST' && url === '/api/jobs') {
      return JSON.parse(String(init?.body ?? '{}')).source === '/repos/refused'
        ? json({ error: 'Too many jobs queued' }, 429)
        : json({ id: newJobId, status: 'QUEUED' }, 202)
    }
    const match = /^\/api\/jobs\/([^/]+)\/(audit|report)$/.exec(url)
    if (match) {
      const entry = summaries[match[1]!]
      if (entry === undefined || entry === 'fail') return json({ error: 'boom' }, 500)
      if (match[2] === 'audit') return json(makeAudit({ couplingFactor: entry.factor }))
      return json(makeReport({ history: { inputCount: entry.commits, survivingTransactions: 0, innerClassEntitiesExcluded: 0, dropCounts: {} } }))
    }
    return json({ error: `unexpected ${url}` }, 500)
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

function Where() {
  const { pathname, state } = useLocation()
  return <p data-testid="location">{pathname}{state ? ` ${JSON.stringify(state)}` : ''}</p>
}

async function renderRepos(state: JobListState, onRetry = vi.fn(), onChanged = vi.fn()) {
  await act(async () => {
    render(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<><Repositories state={state} onRetry={onRetry} onChanged={onChanged} /><Where /></>} />
          <Route path="/runs/:jobId" element={<Where />} />
        </Routes>
      </MemoryRouter>,
    )
  })
  return { onRetry, onChanged }
}

afterEach(() => {
  vi.unstubAllGlobals()
})

// Loaded summaries are cached by job id at module level, so every test uses its own ids (prefix p).
/** Repository alpha: a DONE run (1100 commits, 0.44), a FAILED run, and a DONE run (1200 commits, 0.42). */
const alpha = (p: string) => [
  job(`${p}-1`, '/repos/alpha', 'DONE', '2026-11-01T10:00:00Z'),
  job(`${p}-2`, '/repos/alpha', 'FAILED', '2026-11-02T10:00:00Z', 'timeout while cloning'),
  job(`${p}-3`, '/repos/alpha', 'DONE', '2026-11-03T10:00:00Z'),
]
const alphaSummaries = (p: string): Summaries => ({
  [`${p}-1`]: { factor: 0.44, commits: 1100 },
  [`${p}-3`]: { factor: 0.42, commits: 1200 },
})
/** Repository beta: its only run failed to clone. */
const betaJobs = [job('beta-1', 'https://github.com/acme/beta.git', 'FAILED', '2026-11-04T10:00:00Z', 'Clone timed out after 300 s')]
const ready = (jobs: Job[]): JobListState => ({ status: 'ready', jobs })

test('shows the loading state while the list is read', async () => {
  server({})
  await renderRepos({ status: 'loading' })
  expect(screen.getByRole('status')).toHaveTextContent('Loading repositories')
})

test('lists repositories with the latest factor, its change, status and trend', async () => {
  server(alphaSummaries('lst'))
  await renderRepos(ready([...alpha('lst'), ...betaJobs]))

  const row = await screen.findByRole('row', { name: /alpha/ })
  expect(await within(row).findByText('0.42')).toBeInTheDocument()
  expect(within(row).getByText('-0.02')).toHaveClass('good')
  expect(within(row).getByText('Done')).toBeInTheDocument()
  expect(within(row).getByText('/repos/alpha')).toBeInTheDocument()
  expect(within(row).getByRole('img', { name: 'Coupling factor from 0.44 to 0.42 over 2 runs' })).toBeInTheDocument()

  const beta = screen.getByRole('row', { name: /beta/ })
  expect(within(beta).getByText('Failed')).toBeInTheDocument()
  expect(within(beta).getByText('No completed runs')).toBeInTheDocument()
})

test('a failed summary renders a dash and no trend, never a number', async () => {
  server({ 'fsm-1': { factor: 0.44, commits: 1100 }, 'fsm-3': 'fail' })
  await renderRepos(ready(alpha('fsm')))

  const row = await screen.findByRole('row', { name: /alpha/ })
  // Trend and latest factor both show the dash: only one factor is known, and the latest one is not.
  expect(await within(row).findAllByText('—')).toHaveLength(2)
  expect(within(row).queryByRole('img')).not.toBeInTheDocument()
  expect(within(row).queryByText(/^[+-]\d/)).not.toBeInTheDocument()
})

test('a repository with one DONE run says so instead of drawing a trend', async () => {
  server({ 'solo-1': { factor: 0.3, commits: 500 } })
  await renderRepos(ready([job('solo-1', '/repos/solo', 'DONE', '2026-11-03T10:00:00Z')]))
  const row = await screen.findByRole('row', { name: /solo/ })
  expect(within(row).getByText('single run')).toBeInTheDocument()
  expect(await within(row).findByText('0.30')).toBeInTheDocument()
})

test('summaries are read only for the DONE runs of the repositories shown', async () => {
  const fetchMock = server({})
  await renderRepos(ready(betaJobs))
  await act(async () => {})
  expect(fetchMock.mock.calls.filter((c) => String(c[0]).includes('/audit'))).toHaveLength(0)
})

test('the status chips filter by latest status and show counts', async () => {
  server(alphaSummaries('chp'))
  await renderRepos(ready([...alpha('chp'), ...betaJobs]))

  expect(screen.getByRole('button', { name: 'All 2' })).toHaveAttribute('aria-pressed', 'true')
  expect(screen.getByRole('button', { name: 'Done 1' })).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Failed 1' })).toBeInTheDocument()

  fireEvent.click(screen.getByRole('button', { name: 'Failed 1' }))
  expect(screen.getByRole('button', { name: 'Failed 1' })).toHaveAttribute('aria-pressed', 'true')
  expect(screen.queryByRole('row', { name: /alpha/ })).not.toBeInTheDocument()
  expect(screen.getByRole('row', { name: /beta/ })).toBeInTheDocument()

  fireEvent.click(screen.getByRole('button', { name: 'Done 1' }))
  expect(screen.getByRole('row', { name: /alpha/ })).toBeInTheDocument()
  expect(screen.queryByRole('row', { name: /beta/ })).not.toBeInTheDocument()
})

test('search matches name or source, and an empty result says so', async () => {
  server(alphaSummaries('srch'))
  await renderRepos(ready([...alpha('srch'), ...betaJobs]))

  fireEvent.change(screen.getByRole('searchbox', { name: 'Search repositories' }), { target: { value: 'ACME' } })
  expect(screen.getByRole('row', { name: /beta/ })).toBeInTheDocument()
  expect(screen.queryByRole('row', { name: /alpha/ })).not.toBeInTheDocument()

  fireEvent.change(screen.getByRole('searchbox', { name: 'Search repositories' }), { target: { value: 'zzz' } })
  expect(screen.getByText('No repositories match these filters.')).toBeInTheDocument()
})

test('a row toggles its run history, with Open for DONE runs and Retry and the error for failed ones', async () => {
  server(alphaSummaries('exp'))
  await renderRepos(ready(alpha('exp')))

  const toggle = screen.getByRole('button', { name: /alpha/ })
  expect(toggle).toHaveAttribute('aria-expanded', 'false')
  fireEvent.click(toggle)
  expect(toggle).toHaveAttribute('aria-expanded', 'true')

  const openLinks = screen.getAllByRole('link', { name: 'Open' })
  expect(openLinks.map((a) => a.getAttribute('href'))).toEqual(['/runs/exp-3', '/runs/exp-1'])
  expect(await screen.findByText('1,200')).toBeInTheDocument()
  expect(screen.getByText('1,100')).toBeInTheDocument()
  expect(screen.getByText('timeout while cloning')).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument()

  fireEvent.click(toggle)
  expect(toggle).toHaveAttribute('aria-expanded', 'false')
  expect(screen.queryByRole('link', { name: 'Open' })).not.toBeInTheDocument()
})

test('Retry submits the same source and hands the new job to the form to follow', async () => {
  const fetchMock = server(alphaSummaries('rty'), 'new-7')
  const { onChanged } = await renderRepos(ready(alpha('rty')))

  fireEvent.click(screen.getByRole('button', { name: /alpha/ }))
  await act(async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }))
  })

  expect(fetchMock).toHaveBeenCalledWith('/api/jobs', expect.objectContaining({ method: 'POST', body: JSON.stringify({ source: '/repos/alpha' }) }))
  expect(screen.getByTestId('location')).toHaveTextContent('/ {"watchJobId":"new-7"}')
  expect(onChanged).toHaveBeenCalledTimes(1)
})

test('a refused Retry shows its error in the run row and stays on the page', async () => {
  server({})
  await renderRepos(ready([job('ref-1', '/repos/refused', 'CANCELLED', '2026-11-05T10:00:00Z')]))

  fireEvent.click(screen.getByRole('button', { name: /refused/ }))
  await act(async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }))
  })
  expect(screen.getByRole('alert')).toHaveTextContent('Too many jobs queued')
  expect(screen.getByTestId('location')).toHaveTextContent(/^\/$/)
})

test('a failed list shows the error with a retry that re-reads it', async () => {
  server({})
  const { onRetry } = await renderRepos({ status: 'error' })
  expect(screen.getByRole('alert')).toHaveTextContent('Could not load analyses.')
  fireEvent.click(screen.getByRole('button', { name: 'Retry' }))
  expect(onRetry).toHaveBeenCalledTimes(1)
})
