import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import '@testing-library/jest-dom'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { Shell } from '../Shell'
import { RunContext, type RunState } from '../../context/RunContext'
import { UNREACHABLE_MESSAGE, type Job } from '../../services/api'

function job(id: string, overrides: Partial<Job> = {}): Job {
  return {
    id,
    source: 'https://github.com/acme/spring-petclinic.git',
    status: 'DONE',
    error: null,
    createdAt: '2026-11-10T09:00:00Z',
    finishedAt: '2026-11-10T09:05:00Z',
    ...overrides,
  }
}

/** Shows the current path and router state, so tests can see where a control navigated. */
function Where() {
  const { pathname, state } = useLocation()
  return <p>at {pathname} {state ? JSON.stringify(state) : ''}</p>
}

function renderShell(path: string, run: RunState) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <RunContext.Provider value={run}>
        <Routes>
          <Route path="*" element={<Shell><Where /></Shell>} />
        </Routes>
      </RunContext.Provider>
    </MemoryRouter>,
  )
}

afterEach(() => {
  vi.unstubAllGlobals()
})

test('marks the current section active and names the repository', () => {
  const a = job('job-a')
  renderShell('/runs/job-a/hotspots', { base: '/runs/job-a', jobId: 'job-a', job: a, runs: [a] })

  expect(screen.getByRole('link', { name: 'Hotspots' })).toHaveAttribute('aria-current', 'page')
  expect(screen.getByRole('link', { name: 'Overview' })).not.toHaveAttribute('aria-current')
  expect(screen.getByRole('link', { name: 'Metrics' })).not.toHaveAttribute('aria-current')
  expect(screen.getByRole('link', { name: 'Hotspots' })).toHaveAttribute('href', '/runs/job-a/hotspots')
  expect(screen.getAllByText('spring-petclinic').length).toBeGreaterThan(0)
  expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('Repositories')
  expect(screen.getByRole('button', { name: 'Re-analyze' })).toBeEnabled()
})

test('Hotspots stays active on its Patterns tab, and the rail has no separate Patterns entry', () => {
  const a = job('job-a')
  renderShell('/runs/job-a/hotspots/patterns', { base: '/runs/job-a', jobId: 'job-a', job: a, runs: [a] })

  expect(screen.getByRole('link', { name: 'Hotspots' })).toHaveAttribute('aria-current', 'page')
  expect(screen.queryByRole('link', { name: 'Patterns' })).not.toBeInTheDocument()
  expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('Hotspots')
})

test('Metrics stays active for its reference pages', () => {
  const a = job('job-a')
  renderShell('/runs/job-a/clients', { base: '/runs/job-a', jobId: 'job-a', job: a, runs: [a] })

  expect(screen.getByRole('link', { name: 'Metrics' })).toHaveAttribute('aria-current', 'page')
  expect(screen.getByRole('link', { name: 'Metrics' })).toHaveAttribute('href', '/runs/job-a/class-metrics')
})

test('loaded files have no Re-analyze and no run switch', () => {
  renderShell('/local/packages', { base: '/local', jobId: null, job: null, runs: [] })

  expect(screen.queryByRole('button', { name: 'Re-analyze' })).not.toBeInTheDocument()
  expect(screen.queryByLabelText('Run')).not.toBeInTheDocument()
  expect(screen.getByText('Loaded from files')).toBeInTheDocument()
  expect(screen.getByRole('link', { name: 'Packages' })).toHaveAttribute('aria-current', 'page')
})

test('the run switch moves to the same section of another run', async () => {
  const user = userEvent.setup()
  const older = job('job-a', { finishedAt: '2026-11-09T09:00:00Z' })
  const newer = job('job-b', { finishedAt: '2026-11-11T09:00:00Z' })
  renderShell('/runs/job-a/hotspots', { base: '/runs/job-a', jobId: 'job-a', job: older, runs: [newer, older] })

  const select = screen.getByLabelText('Run')
  expect(select).toHaveValue('job-a')
  await user.selectOptions(select, 'job-b')

  expect(screen.getByText(/at \/runs\/job-b\/hotspots/)).toBeInTheDocument()
})

test('the run switch is hidden when there is only one run', () => {
  const a = job('job-a')
  renderShell('/runs/job-a', { base: '/runs/job-a', jobId: 'job-a', job: a, runs: [a] })
  expect(screen.queryByLabelText('Run')).not.toBeInTheDocument()
})

test('Re-analyze submits the same source and goes home with watchJobId', async () => {
  const fetchMock = vi.fn(async () => new Response(JSON.stringify({ id: 'job-new', status: 'QUEUED' }), { status: 202 }))
  vi.stubGlobal('fetch', fetchMock)
  const a = job('job-a')
  renderShell('/runs/job-a', { base: '/runs/job-a', jobId: 'job-a', job: a, runs: [a] })

  fireEvent.click(screen.getByRole('button', { name: 'Re-analyze' }))

  expect(fetchMock).toHaveBeenCalledWith('/api/jobs', expect.objectContaining({
    method: 'POST',
    body: JSON.stringify({ source: a.source }),
  }))
  await waitFor(() => expect(screen.getByText(/at \/ .*job-new/)).toBeInTheDocument())
})

test('a failed Re-analyze shows the error and re-enables the button', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => {
    throw new TypeError('Failed to fetch')
  }))
  const a = job('job-a')
  renderShell('/runs/job-a', { base: '/runs/job-a', jobId: 'job-a', job: a, runs: [a] })

  fireEvent.click(screen.getByRole('button', { name: 'Re-analyze' }))

  expect(await screen.findByRole('alert')).toHaveTextContent(UNREACHABLE_MESSAGE)
  expect(screen.getByRole('button', { name: 'Re-analyze' })).toBeEnabled()
})
