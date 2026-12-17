import { cancelJob, loadBundle, loadRunSummary } from '../api'
import { makeAdvice, makeAudit, makeReport } from '../../lib/__tests__/fixtures'

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const flush = () => new Promise((resolve) => setTimeout(resolve, 0))

afterEach(() => {
  vi.unstubAllGlobals()
})

test('cancelJob posts an empty JSON body to the cancel endpoint and returns the job', async () => {
  const fn = vi.fn(async () => json({ id: 'x1', source: '/r', status: 'CANCELLED', error: null, createdAt: 'a', finishedAt: 'b' }))
  vi.stubGlobal('fetch', fn)

  const job = await cancelJob('x1')

  expect(fn).toHaveBeenCalledWith('/api/jobs/x1/cancel', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: '{}',
  })
  expect(job.status).toBe('CANCELLED')
})

test('cancelJob maps a refused cancel to the server error', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => json({ error: 'job already finished' }, 409)))
  await expect(cancelJob('x2')).rejects.toThrow('job already finished')
})

test('loadRunSummary reads the coupling factor and input commits, and caches the result', async () => {
  const fn = vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input)
    if (url.endsWith('/audit')) return json(makeAudit({ couplingFactor: 0.42 }))
    return json(makeReport({ history: { inputCount: 1482, survivingTransactions: 1107, innerClassEntitiesExcluded: 0, dropCounts: {} } }))
  })
  vi.stubGlobal('fetch', fn)

  expect(await loadRunSummary('sum-1')).toEqual({ couplingFactor: 0.42, inputCommits: 1482 })
  expect(await loadRunSummary('sum-1')).toEqual({ couplingFactor: 0.42, inputCommits: 1482 })
  expect(fn).toHaveBeenCalledTimes(2)
})

test('loadRunSummary shares one load between callers that ask at the same time, and retries after a failure', async () => {
  let fail = true
  const fn = vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input)
    if (fail) return json({ error: 'boom' }, 500)
    if (url.endsWith('/audit')) return json(makeAudit({ couplingFactor: 0.1 }))
    return json(makeReport({ history: { inputCount: 7, survivingTransactions: 5, innerClassEntitiesExcluded: 0, dropCounts: {} } }))
  })
  vi.stubGlobal('fetch', fn)

  const failed = await Promise.allSettled([loadRunSummary('sum-shared'), loadRunSummary('sum-shared')])
  expect(failed.map((r) => r.status)).toEqual(['rejected', 'rejected'])
  expect(fn).toHaveBeenCalledTimes(2)

  fail = false
  fn.mockClear()
  const [a, b] = await Promise.all([loadRunSummary('sum-shared'), loadRunSummary('sum-shared')])
  expect(a).toEqual({ couplingFactor: 0.1, inputCommits: 7 })
  expect(b).toBe(a)
  expect(fn).toHaveBeenCalledTimes(2)
})

test('loadRunSummary maps the contract string forms of a non-finite factor', async () => {
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL) =>
    String(input).endsWith('/audit')
      ? json(makeAudit({ couplingFactor: 'NaN' }))
      : json(makeReport()),
  ))
  const summary = await loadRunSummary('sum-nan')
  expect(Number.isNaN(summary.couplingFactor)).toBe(true)
})

test('a failed summary is not cached, so a later load reads again', async () => {
  let fail = true
  const fn = vi.fn(async (input: RequestInfo | URL) => {
    if (fail) return json({ error: 'boom' }, 500)
    return String(input).endsWith('/audit') ? json(makeAudit({ couplingFactor: 0.3 })) : json(makeReport())
  })
  vi.stubGlobal('fetch', fn)

  await expect(loadRunSummary('sum-retry')).rejects.toThrow('boom')
  fail = false
  expect(await loadRunSummary('sum-retry')).toEqual({ couplingFactor: 0.3, inputCommits: 10 })
})

test('at most four summary loads are in flight; the next starts when one finishes', async () => {
  const waiting = new Map<string, (res: Response) => void>()
  vi.stubGlobal('fetch', vi.fn((input: RequestInfo | URL) => new Promise<Response>((resolve) => waiting.set(String(input), resolve))))

  const ids = ['cap-1', 'cap-2', 'cap-3', 'cap-4', 'cap-5', 'cap-6']
  const loads = ids.map((id) => loadRunSummary(id))
  await flush()
  const audits = () => [...waiting.keys()].filter((k) => k.endsWith('/audit'))
  expect(audits()).toHaveLength(4)
  expect(audits()).not.toContain('/api/jobs/cap-5/audit')

  // Answering removes a request from the in-flight set.
  for (const [key, body] of [['/api/jobs/cap-1/audit', makeAudit({ couplingFactor: 0.5 })], ['/api/jobs/cap-1/report', makeReport()]] as const) {
    const answer = waiting.get(key)!
    waiting.delete(key)
    answer(json(body))
  }
  await expect(loads[0]).resolves.toEqual({ couplingFactor: 0.5, inputCommits: 10 })
  await flush()
  expect(audits()).toContain('/api/jobs/cap-5/audit')
  expect(audits()).toHaveLength(4)
})

/** Serves the five artifacts of a run; advice answers with `adviceResponse`. */
function bundleFetch(adviceResponse: Response | null) {
  return vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input)
    if (url.endsWith('/audit')) return json(makeAudit())
    if (url.endsWith('/report')) return json(makeReport())
    if (url.endsWith('/graph')) return new Response('', { status: 200 })
    if (url.endsWith('/advice')) return adviceResponse ?? new Response('', { status: 404 })
    return new Response('', { status: 404 })
  })
}

test('loadBundle returns advice null when /advice is not found', async () => {
  vi.stubGlobal('fetch', bundleFetch(null))
  const bundle = await loadBundle('run-1')
  expect(bundle.advice).toBeNull()
})

test('loadBundle returns advice null when /advice is not valid JSON or not an advice document', async () => {
  vi.stubGlobal('fetch', bundleFetch(new Response('{not json', { status: 200 })))
  expect((await loadBundle('run-3')).advice).toBeNull()
  vi.stubGlobal('fetch', bundleFetch(json({ repo: 'x' })))
  expect((await loadBundle('run-4')).advice).toBeNull()
})

test('loadBundle parses advice when /advice answers 200', async () => {
  const advice = makeAdvice({ repo: 'acme/svc' })
  vi.stubGlobal('fetch', bundleFetch(json(advice)))
  const bundle = await loadBundle('run-2')
  expect(bundle.advice).toEqual(advice)
})
