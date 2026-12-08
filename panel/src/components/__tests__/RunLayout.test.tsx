import { act, fireEvent, render, screen } from '@testing-library/react'
import '@testing-library/jest-dom'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { RunLayout } from '../RunLayout'
import { useRun } from '../../context/RunContext'
import { useData } from '../../context/DataContext'
import type { Job } from '../../services/api'
import { makeAudit, makeEdge, makeReport } from '../../lib/__tests__/fixtures'

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

function job(id: string, overrides: Partial<Job> = {}): Job {
  return {
    id,
    source: '/srv/hikari',
    status: 'DONE',
    error: null,
    createdAt: '2026-11-10T09:00:00Z',
    finishedAt: '2026-11-10T09:05:00Z',
    ...overrides,
  }
}

/** A fake chc serve for one run. `jobReadFailures` makes the first status reads fail; `auditStatus` fails the audit artifact. */
function fakeServer(run: Job, jobs: Job[], opts: { jobReadFailures?: number; auditStatus?: number } = {}) {
  let jobReads = 0
  const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input)
    const base = `/api/jobs/${run.id}`
    if (url === '/api/jobs') return json(jobs)
    if (url === base) {
      jobReads += 1
      if (jobReads <= (opts.jobReadFailures ?? 0)) return json({ error: 'boom' }, 500)
      return json(run)
    }
    if (url === `${base}/audit`) return opts.auditStatus ? json({ error: 'audit missing' }, opts.auditStatus) : json(makeAudit())
    if (url === `${base}/report`) return json(makeReport())
    if (url === `${base}/graph`) return new Response(JSON.stringify(makeEdge()) + '\n')
    return json({ error: `not found ${url}` }, 404)
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

/** Shows what the page under the layout sees: the loaded repo path and the run context. */
function Probe() {
  const bundle = useData()
  const run = useRun()
  return (
    <p>
      {bundle ? `loaded ${bundle.report.repoPath}` : 'no bundle'} | base {run.base} | runs {run.runs.map((r) => r.id).join(',')}
    </p>
  )
}

function renderRun(jobId: string) {
  return render(
    <MemoryRouter initialEntries={[`/runs/${jobId}`]}>
      <Routes>
        <Route path="/runs/:jobId" element={<RunLayout />}>
          <Route index element={<Probe />} />
        </Route>
        <Route path="/" element={<p>Home page</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

afterEach(() => {
  vi.unstubAllGlobals()
})

test('shows a loading state until the run is ready', async () => {
  const run = job('job-loading')
  fakeServer(run, [run])
  renderRun('job-loading')
  expect(screen.getByRole('status')).toHaveTextContent('Loading analysis')

  expect(await screen.findByText(/loaded HikariCP/)).toBeInTheDocument()
  expect(screen.queryByRole('status')).not.toBeInTheDocument()
})

test('provides the bundle and the run base, with only sibling DONE runs of the same source', async () => {
  const current = job('job-ready', { finishedAt: '2026-11-10T09:05:00Z' })
  const newer = job('job-newer', { finishedAt: '2026-11-11T09:05:00Z' })
  const failed = job('job-failed', { status: 'FAILED', finishedAt: '2026-11-11T10:00:00Z' })
  const other = job('job-other', { source: '/srv/other', finishedAt: '2026-11-11T11:00:00Z' })
  fakeServer(current, [current, newer, failed, other])
  renderRun('job-ready')

  expect(await screen.findByText(/loaded HikariCP/)).toBeInTheDocument()
  expect(screen.getByText(/base \/runs\/job-ready/)).toBeInTheDocument()
  expect(screen.getByText(/runs job-newer,job-ready$/)).toBeInTheDocument()
})

test('shows the error with Retry, and Retry loads the run', async () => {
  const run = job('job-retry')
  fakeServer(run, [run], { jobReadFailures: 1 })
  renderRun('job-retry')

  expect(await screen.findByRole('alert')).toHaveTextContent('boom')
  expect(screen.getByRole('link', { name: 'Back to repositories' })).toHaveAttribute('href', '/')

  await act(async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }))
  })
  expect(await screen.findByText(/loaded HikariCP/)).toBeInTheDocument()
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()
})

test('shows the error when an artifact cannot be loaded', async () => {
  const run = job('job-artifact')
  fakeServer(run, [run], { auditStatus: 500 })
  renderRun('job-artifact')

  expect(await screen.findByRole('alert')).toHaveTextContent('audit missing')
})
