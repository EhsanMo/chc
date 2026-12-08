import { act, render, screen, within } from '@testing-library/react'
import '@testing-library/jest-dom'
import { MemoryRouter } from 'react-router-dom'
import HomeDashboard from '../HomeDashboard'
import type { Job, JobStatus } from '../../services/api'
import { makeAudit, makeReport } from '../../lib/__tests__/fixtures'

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

function job(id: string, source: string, status: JobStatus, finishedAt: string, error: string | null = null): Job {
  return { id, source, status, error, createdAt: finishedAt, finishedAt }
}

/** A fake chc serve: summaries by job id, where `'fail'` answers 500 for that job. */
function server(summaries: Record<string, { factor: number } | 'fail'>) {
  const fn = vi.fn(async (input: RequestInfo | URL) => {
    const match = /^\/api\/jobs\/([^/]+)\/(audit|report)$/.exec(String(input))
    if (!match) return json({ error: 'unexpected' }, 500)
    const entry = summaries[match[1]!]
    if (entry === undefined || entry === 'fail') return json({ error: 'boom' }, 500)
    if (match[2] === 'audit') return json(makeAudit({ couplingFactor: entry.factor }))
    return json(makeReport())
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

afterEach(() => {
  vi.unstubAllGlobals()
})

// Loaded summaries are cached by job id at module level, so every test uses its own ids (prefix p).
function fixtures(p: string): Job[] {
  return [
    job(`${p}-g1`, '/repos/gateway', 'DONE', '2026-11-01T10:00:00Z'),
    job(`${p}-g2`, '/repos/gateway', 'DONE', '2026-11-02T10:00:00Z'),
    job(`${p}-b1`, 'https://example.com/acme/billing.git', 'FAILED', '2026-11-03T10:00:00Z', 'Clone timed out after 300 s'),
    job(`${p}-l1`, '/repos/ledger', 'DONE', '2026-10-30T10:00:00Z'),
  ]
}

function renderDashboard(jobs: Job[]) {
  return render(
    <MemoryRouter>
      <HomeDashboard jobs={jobs} />
    </MemoryRouter>,
  )
}

test('the stat band counts repositories, analyses, running runs and failed latest runs', async () => {
  server({ 'st-g1': { factor: 0.03 }, 'st-g2': { factor: 0.01 }, 'st-l1': 'fail' })
  renderDashboard(fixtures('st'))

  const band = screen.getByRole('region', { name: 'Summary' })
  const cell = (label: string) => within(band).getByText(label).parentElement!
  expect(cell('Repositories')).toHaveTextContent('3')
  expect(cell('Analyses')).toHaveTextContent('4')
  expect(cell('Running now')).toHaveTextContent('0')
  expect(cell('Last run failed')).toHaveTextContent('1')
  expect(within(cell('Last run failed')).getByText('1')).toHaveClass('hd-high')
})

test('a repository shows its latest factor, the change from the previous analysis and one dot per analysis', async () => {
  server({ 'rw-g1': { factor: 0.03 }, 'rw-g2': { factor: 0.01 }, 'rw-l1': 'fail' })
  renderDashboard(fixtures('rw'))

  const track = await screen.findByRole('img', { name: 'gateway: coupling factor 0.01, 2 analyses, down 0.02 from the previous one' })
  const row = track.closest('li')!
  expect(within(row).getByText('0.01')).toHaveClass('hd-factor')
  const delta = within(row).getByText('-0.02')
  expect(delta).toHaveClass('good')
  expect(delta).toHaveAttribute('title', 'Down 0.02 from the previous analysis')
  expect(track.querySelectorAll('circle')).toHaveLength(2)
  expect(track.querySelectorAll('circle.hd-dot-new')).toHaveLength(1)
  expect(within(row).getByRole('link', { name: 'gateway' })).toHaveAttribute('href', '/runs/rw-g2')
  expect(screen.getByText('0.05')).toBeInTheDocument()
})

test('a repository with one analysis shows no delta', async () => {
  server({ 'one-g1': { factor: 0.2 } })
  renderDashboard([job('one-g1', '/repos/one', 'DONE', '2026-11-01T10:00:00Z')])
  const track = await screen.findByRole('img', { name: 'one: coupling factor 0.20, 1 analysis' })
  expect(track.closest('li')!.querySelector('.hd-delta')).toBeNull()
})

test('a failed run is listed under recent analyses with its error and a Failed tag', async () => {
  server({ 'rc-g1': { factor: 0.03 }, 'rc-g2': { factor: 0.01 }, 'rc-l1': 'fail' })
  renderDashboard(fixtures('rc'))

  const recent = screen.getByRole('region', { name: 'Recent analyses' })
  const items = within(recent).getAllByRole('listitem')
  expect(items).toHaveLength(4)
  expect(within(items[0]!).getByText('billing')).toBeInTheDocument()
  expect(within(items[0]!).getByText('Failed')).toHaveClass('tag', 'high')
  expect(within(items[0]!).getByText('Clone timed out after 300 s')).toHaveAttribute('title', 'Clone timed out after 300 s')
  expect(within(items[0]!).queryByRole('link')).not.toBeInTheDocument()
})

test('a repository whose summary fails shows Not available', async () => {
  server({ 'na-g1': { factor: 0.03 }, 'na-g2': { factor: 0.01 }, 'na-l1': 'fail' })
  renderDashboard(fixtures('na'))
  expect(await screen.findByText('Not available')).toBeInTheDocument()
  const factors = screen.getByRole('region', { name: 'Coupling factor by repository' })
  const ledger = within(factors).getByRole('link', { name: 'ledger' }).closest('li')!
  expect(within(ledger).getByText('Not available')).toBeInTheDocument()
})

test('loads each DONE summary once and draws the axis to the largest factor', async () => {
  const fetchMock = server({ 'ax-g1': { factor: 0.03 }, 'ax-g2': { factor: 0.01 }, 'ax-l1': { factor: 0.4 } })
  await act(async () => {
    renderDashboard(fixtures('ax'))
  })
  expect(await screen.findByText('0.50')).toBeInTheDocument()
  const audits = fetchMock.mock.calls.filter((c) => String(c[0]).endsWith('/audit'))
  expect(audits).toHaveLength(3)
})
