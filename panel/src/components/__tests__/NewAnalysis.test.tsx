import { act, fireEvent, render, screen, within } from '@testing-library/react'
import '@testing-library/jest-dom'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import NewAnalysis from '../NewAnalysis'
import { UNREACHABLE_MESSAGE } from '../../services/api'

type Handler = (method: string, url: string) => Response | Promise<Response>

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

function installFetch(handler: Handler) {
  const fn = vi.fn((input: RequestInfo | URL, init?: RequestInit) => handler(init?.method ?? 'GET', String(input)))
  vi.stubGlobal('fetch', fn)
  return fn
}

/** A fake chc serve: POST creates job-1 (QUEUED); each GET /api/jobs/job-1 returns the next status. */
function jobServer(statuses: { status: string; error?: string }[]) {
  let polls = 0
  return installFetch((method, url) => {
    if (method === 'POST' && url === '/api/jobs') return json({ id: 'job-1', status: 'QUEUED' }, 202)
    if (method === 'GET' && url === '/api/jobs/job-1') {
      const s = statuses[Math.min(polls++, statuses.length - 1)]!
      return json({ id: 'job-1', source: '/repo', status: s.status, error: s.error ?? null, createdAt: '2026-11-11T10:00:00Z', finishedAt: null })
    }
    return json({ error: `unexpected ${url}` }, 500)
  })
}

const jobCalls = (fetchMock: ReturnType<typeof installFetch>, id = 'job-1') =>
  fetchMock.mock.calls.filter((c) => String(c[0]) === `/api/jobs/${id}`).length

/** Shows where the router ended up, so tests can see navigation. */
function Where() {
  const { pathname, state } = useLocation()
  return <p data-testid="location">{pathname}{state ? ` ${JSON.stringify(state)}` : ''}</p>
}

async function renderAt(path: string, props: Partial<Parameters<typeof NewAnalysis>[0]> = {}, state?: unknown) {
  const onJobsChanged = props.onJobsChanged ?? vi.fn()
  await act(async () => {
    render(
      <MemoryRouter initialEntries={[{ pathname: path, state }]}>
        <Routes>
          <Route path="/" element={<><NewAnalysis onJobsChanged={onJobsChanged} /><Where /></>} />
          <Route path="/runs/:jobId" element={<Where />} />
        </Routes>
      </MemoryRouter>,
    )
  })
  return { onJobsChanged }
}

const input = () => screen.getByLabelText('Local directory or git URL')

async function submit(source: string) {
  fireEvent.change(input(), { target: { value: source } })
  await act(async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Analyze' }))
  })
}

async function tick(ms = 1500) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms)
  })
}

beforeEach(() => {
  vi.useFakeTimers()
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

test('submits the source, follows the stages and opens the finished job', async () => {
  const fetchMock = jobServer([{ status: 'ANALYZING' }, { status: 'DONE' }])
  const { onJobsChanged } = await renderAt('/')

  await submit('/repo')
  expect(fetchMock).toHaveBeenCalledWith('/api/jobs', expect.objectContaining({
    method: 'POST',
    body: JSON.stringify({ source: '/repo' }),
  }))
  const stepper = screen.getByRole('list', { name: 'Analysis progress' })
  expect(within(stepper).getByText('Queued')).toHaveAttribute('aria-current', 'step')

  await tick()
  expect(within(stepper).getByText('Analyzing')).toHaveAttribute('aria-current', 'step')
  expect(within(stepper).getByText('Queued').className).toContain('done')
  expect(within(stepper).getByText('Done')).not.toHaveAttribute('aria-current')

  await tick()
  expect(screen.getByTestId('location')).toHaveTextContent('/runs/job-1')
  expect(onJobsChanged).toHaveBeenCalledTimes(1)
})

test('one transient status error is retried and the job still opens', async () => {
  let polls = 0
  installFetch((method, url) => {
    if (method === 'POST' && url === '/api/jobs') return json({ id: 'job-1', status: 'QUEUED' }, 202)
    if (method === 'GET' && url === '/api/jobs/job-1') {
      polls += 1
      if (polls === 1) return json({ error: 'database is locked' }, 500)
      return json({ id: 'job-1', source: '/repo', status: 'DONE', error: null, createdAt: '2026-11-11T10:00:00Z', finishedAt: null })
    }
    return json({ error: `unexpected ${url}` }, 500)
  })
  await renderAt('/')

  await submit('/repo')
  await tick()
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()

  await tick()
  expect(screen.getByTestId('location')).toHaveTextContent('/runs/job-1')
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()
})

test('gives up after three consecutive failed status reads and refreshes the job list', async () => {
  const fetchMock = installFetch((method, url) => {
    if (method === 'POST' && url === '/api/jobs') return json({ id: 'job-1', status: 'QUEUED' }, 202)
    if (url === '/api/jobs/job-1') return json({ error: 'database is locked' }, 500)
    return json({ error: `unexpected ${url}` }, 500)
  })
  const { onJobsChanged } = await renderAt('/')

  await submit('/repo')
  await tick()
  await tick()
  await tick()
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  expect(jobCalls(fetchMock)).toBe(3)

  await tick()
  expect(jobCalls(fetchMock)).toBe(4)
  expect(screen.getByRole('alert')).toHaveTextContent('Error: database is locked')
  expect(input()).toBeEnabled()
  expect(onJobsChanged).toHaveBeenCalledTimes(1)
})

test('shows the server error when the job fails and does not navigate', async () => {
  const fetchMock = jobServer([{ status: 'ANALYZING' }, { status: 'FAILED', error: 'clone failed: repository not found' }])
  const { onJobsChanged } = await renderAt('/')

  await submit('/repo')
  await tick()
  await tick()

  expect(screen.getByRole('alert')).toHaveTextContent('Failed: clone failed: repository not found')
  expect(screen.getByTestId('location')).toHaveTextContent(/^\/$/)
  expect(input()).toBeEnabled()
  expect(onJobsChanged).toHaveBeenCalledTimes(1)

  await tick()
  expect(jobCalls(fetchMock)).toBe(2)
})

test('cancel calls the cancel endpoint and reports the job as cancelled', async () => {
  let cancelled = false
  const fetchMock = installFetch((method, url) => {
    if (method === 'POST' && url === '/api/jobs') return json({ id: 'job-1', status: 'QUEUED' }, 202)
    if (method === 'POST' && url === '/api/jobs/job-1/cancel') {
      cancelled = true
      return json({ id: 'job-1', source: '/repo', status: 'CANCELLED', error: 'cancelled', createdAt: '2026-11-11T10:00:00Z', finishedAt: '2026-11-11T10:01:00Z' })
    }
    if (method === 'GET' && url === '/api/jobs/job-1') return json({ id: 'job-1', source: '/repo', status: 'ANALYZING', error: null, createdAt: '2026-11-11T10:00:00Z', finishedAt: null })
    return json({ error: `unexpected ${url}` }, 500)
  })
  const { onJobsChanged } = await renderAt('/')

  await submit('/repo')
  await tick()
  await act(async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))
  })

  const cancelCall = fetchMock.mock.calls.find((c) => String(c[0]) === '/api/jobs/job-1/cancel')!
  expect(cancelCall[1]).toMatchObject({ method: 'POST', body: '{}', headers: { 'Content-Type': 'application/json' } })
  expect(cancelled).toBe(true)
  expect(screen.getByRole('alert')).toHaveTextContent('Analysis cancelled.')
  expect(screen.queryByRole('button', { name: 'Cancel' })).not.toBeInTheDocument()
  expect(input()).toBeEnabled()
  expect(onJobsChanged).toHaveBeenCalledTimes(1)

  const polls = jobCalls(fetchMock)
  await tick()
  expect(jobCalls(fetchMock)).toBe(polls)
})

test('a status reply that arrives after cancel does not restart polling', async () => {
  let releaseStatus!: (r: Response) => void
  let reads = 0
  const fetchMock = installFetch((method, url) => {
    if (method === 'POST' && url === '/api/jobs') return json({ id: 'job-1', status: 'QUEUED' }, 202)
    if (method === 'POST' && url === '/api/jobs/job-1/cancel') {
      return json({ id: 'job-1', source: '/repo', status: 'CANCELLED', error: 'cancelled', createdAt: '2026-11-11T10:00:00Z', finishedAt: '2026-11-11T10:01:00Z' })
    }
    if (method === 'GET' && url === '/api/jobs/job-1') {
      reads += 1
      if (reads === 1) return new Promise<Response>((resolve) => { releaseStatus = resolve })
      return json({ id: 'job-1', source: '/repo', status: 'ANALYZING', error: null, createdAt: '2026-11-11T10:00:00Z', finishedAt: null })
    }
    return json({ error: `unexpected ${url}` }, 500)
  })
  await renderAt('/')

  await submit('/repo')
  await tick()
  expect(jobCalls(fetchMock)).toBe(1)
  await act(async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))
  })
  expect(screen.getByRole('alert')).toHaveTextContent('Analysis cancelled.')

  await act(async () => {
    releaseStatus(json({ id: 'job-1', source: '/repo', status: 'ANALYZING', error: null, createdAt: '2026-11-11T10:00:00Z', finishedAt: null }))
  })
  await tick()
  await tick()
  expect(jobCalls(fetchMock)).toBe(1)
  expect(screen.queryByRole('button', { name: 'Cancel' })).not.toBeInTheDocument()
})

test('a refused cancel shows the error and keeps following the job until it is done', async () => {
  let polls = 0
  installFetch((method, url) => {
    if (method === 'POST' && url === '/api/jobs') return json({ id: 'job-1', status: 'QUEUED' }, 202)
    if (method === 'POST' && url === '/api/jobs/job-1/cancel') return json({ error: 'job already finished' }, 409)
    if (method === 'GET' && url === '/api/jobs/job-1') {
      polls += 1
      return json({ id: 'job-1', source: '/repo', status: 'DONE', error: null, createdAt: '2026-11-11T10:00:00Z', finishedAt: null })
    }
    return json({ error: `unexpected ${url}` }, 500)
  })
  await renderAt('/')

  await submit('/repo')
  await act(async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))
  })
  expect(screen.getByRole('alert')).toHaveTextContent('Error: job already finished')

  await tick()
  expect(polls).toBe(1)
  expect(screen.getByTestId('location')).toHaveTextContent('/runs/job-1')
})

test('shows the unreachable message when chc serve is down', async () => {
  installFetch(() => {
    throw new TypeError('Failed to fetch')
  })
  await renderAt('/')

  await submit('/repo')

  expect(screen.getByRole('alert')).toHaveTextContent(`Error: ${UNREACHABLE_MESSAGE}`)
  expect(input()).toBeEnabled()
})

test('disables the field and the button while the job runs', async () => {
  jobServer([{ status: 'ANALYZING' }])
  await renderAt('/')

  await submit('/repo')
  expect(input()).toBeDisabled()
  expect(screen.getByRole('button', { name: 'Analyze' })).toBeDisabled()

  await tick()
  expect(input()).toBeDisabled()
  expect(screen.getByRole('button', { name: 'Analyze' })).toBeDisabled()
})

test('the Analyze button stays disabled while the field is empty', async () => {
  installFetch(() => json([]))
  await renderAt('/')
  expect(screen.getByRole('button', { name: 'Analyze' })).toBeDisabled()
  fireEvent.change(input(), { target: { value: '   ' } })
  expect(screen.getByRole('button', { name: 'Analyze' })).toBeDisabled()
})

test('a job handed over in router state is followed without a submit, and the state is then cleared', async () => {
  const fetchMock = installFetch((method, url) => {
    if (method === 'GET' && url === '/api/jobs/job-9') return json({ id: 'job-9', source: '/repo', status: 'CLONING', error: null, createdAt: '2026-11-11T10:00:00Z', finishedAt: null })
    return json({ error: `unexpected ${method} ${url}` }, 500)
  })
  await renderAt('/', {}, { watchJobId: 'job-9' })
  await tick()
  expect(within(screen.getByRole('list', { name: 'Analysis progress' })).getByText('Cloning')).toHaveAttribute('aria-current', 'step')
  expect(fetchMock.mock.calls.some((c) => c[1]?.method === 'POST')).toBe(false)
  expect(screen.getByTestId('location')).not.toHaveTextContent('watchJobId')

  fetchMock.mockImplementation(async () => json({ id: 'job-9', source: '/repo', status: 'DONE', error: null, createdAt: '2026-11-11T10:00:00Z', finishedAt: null }))
  await tick()
  expect(screen.getByTestId('location')).toHaveTextContent('/runs/job-9')
})

test('stops polling after unmount', async () => {
  const fetchMock = jobServer([{ status: 'ANALYZING' }])
  let view!: ReturnType<typeof render>
  await act(async () => {
    view = render(
      <MemoryRouter>
        <NewAnalysis onJobsChanged={vi.fn()} />
      </MemoryRouter>,
    )
  })
  const { unmount } = view
  await submit('/repo')
  await tick()
  expect(jobCalls(fetchMock)).toBe(1)

  unmount()
  await tick()
  await tick()
  expect(jobCalls(fetchMock)).toBe(1)
})
