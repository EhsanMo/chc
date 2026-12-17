import type { Bundle } from '../types/bundle.js'
import type { AdviceJson, GraphEdge, MethodEdge } from '../types/contract.gen.js'
import { parseAdviceJson, parseAuditJson, parseJsonl, parseRankingJson, parseReportJson, toNum } from '../lib/parseReport.js'

/** Client for `chc serve`. Calls are relative so the Vite dev/preview proxy forwards them to 127.0.0.1:8787. */

export type JobStatus = 'QUEUED' | 'CLONING' | 'ANALYZING' | 'DONE' | 'FAILED' | 'CANCELLED'

export interface Job {
  id: string
  source: string
  status: JobStatus
  error: string | null
  createdAt: string
  finishedAt: string | null
}

export const UNREACHABLE_MESSAGE = 'chc serve is not reachable - start it with `bin/chc serve`'
export const TOKEN_MESSAGE =
  'chc serve rejected the access token - start the panel with CHC_SERVE_TOKEN set to the token that chc serve printed'

/** fetch with network failures mapped to UNREACHABLE_MESSAGE and non-2xx mapped to the server's `error`. */
async function request(path: string, init?: RequestInit): Promise<Response> {
  let res: Response
  try {
    res = await fetch(path, init)
  } catch {
    throw new Error(UNREACHABLE_MESSAGE)
  }
  if (!res.ok) throw await httpError(res)
  return res
}

async function httpError(res: Response): Promise<Error> {
  if (res.status === 401) return new Error(TOKEN_MESSAGE)
  const text = await res.text().catch(() => '')
  try {
    const body: unknown = JSON.parse(text)
    if (body && typeof body === 'object' && typeof (body as { error?: unknown }).error === 'string') {
      return new Error((body as { error: string }).error)
    }
  } catch {
    // not JSON: fall through
  }
  // Through the Vite proxy a stopped server answers 5xx with no JSON body.
  if (res.status >= 500) return new Error(UNREACHABLE_MESSAGE)
  return new Error(`HTTP ${res.status}`)
}

/** Best-effort read: null on network failure or non-2xx. */
async function getOptional<T>(path: string, read: (res: Response) => Promise<T>): Promise<T | null> {
  let res: Response
  try {
    res = await fetch(path)
  } catch {
    return null
  }
  return res.ok ? read(res) : null
}

export async function submitJob(source: string): Promise<{ id: string; status: JobStatus }> {
  const res = await request('/api/jobs', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ source }),
  })
  return res.json()
}

export async function listJobs(): Promise<Job[]> {
  const res = await request('/api/jobs')
  return res.json()
}

export async function getJob(id: string): Promise<Job> {
  const res = await request(`/api/jobs/${encodeURIComponent(id)}`)
  return res.json()
}

/** Cancels a queued, cloning or analysing job. The server answers 409 when the job already finished. */
export async function cancelJob(id: string): Promise<Job> {
  const res = await request(`/api/jobs/${encodeURIComponent(id)}/cancel`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: '{}',
  })
  return res.json()
}

export interface RunSummary {
  couplingFactor: number
  inputCommits: number
}

/** Successful summaries by job id. Output of a DONE job never changes, so a cached entry stays valid. */
const summaryCache = new Map<string, RunSummary>()
/** Loads in progress by job id. */
const summaryInFlight = new Map<string, Promise<RunSummary>>()
/** At most this many summary loads run at once; the rest wait their turn. */
const MAX_SUMMARY_LOADS = 4
let summaryLoadsInFlight = 0
const summaryWaiters: (() => void)[] = []

async function acquireSummarySlot(): Promise<void> {
  if (summaryLoadsInFlight < MAX_SUMMARY_LOADS) {
    summaryLoadsInFlight += 1
    return
  }
  // The releasing load hands its slot over, so the count is not changed here.
  await new Promise<void>((resolve) => summaryWaiters.push(resolve))
}

function releaseSummarySlot(): void {
  const next = summaryWaiters.shift()
  if (next) next()
  else summaryLoadsInFlight -= 1
}

/** Coupling factor and commit count of a DONE job, read from its audit and report. Failures are not cached. */
export function loadRunSummary(id: string): Promise<RunSummary> {
  const cached = summaryCache.get(id)
  if (cached) return Promise.resolve(cached)
  // Callers that ask while a load is running share it, so the home page's two views fetch each run once.
  const pending = summaryInFlight.get(id)
  if (pending) return pending
  const load = fetchRunSummary(id)
  summaryInFlight.set(id, load)
  const forget = () => void summaryInFlight.delete(id)
  load.then(forget, forget)
  return load
}

async function fetchRunSummary(id: string): Promise<RunSummary> {
  await acquireSummarySlot()
  try {
    const base = `/api/jobs/${encodeURIComponent(id)}`
    const [audit, report] = await Promise.all([
      request(`${base}/audit`).then((r) => r.json() as Promise<unknown>),
      request(`${base}/report`).then((r) => r.json() as Promise<unknown>),
    ])
    const parsedAudit = parseAuditJson(audit)
    const parsedReport = parseReportJson(report)
    const inputCount: unknown = parsedReport.history.inputCount
    if (typeof inputCount !== 'number') throw new Error('Expected number for history.inputCount')
    const summary = { couplingFactor: toNum(parsedAudit.couplingFactor), inputCommits: inputCount }
    summaryCache.set(id, summary)
    return summary
  } finally {
    releaseSummarySlot()
  }
}

/** Advice is a nice-to-have: a response that does not parse yields null, not a failed bundle. */
function parseAdviceOrNull(advice: unknown): AdviceJson | null {
  if (advice === null) return null
  try {
    return parseAdviceJson(advice)
  } catch {
    return null
  }
}

/** Loads the artifacts of a DONE job. audit, report and graph are required; ranking, advice and methods are optional. */
export async function loadBundle(id: string): Promise<Bundle> {
  const base = `/api/jobs/${encodeURIComponent(id)}`
  const [audit, report, graph, ranking, advice, methods] = await Promise.all([
    request(`${base}/audit`).then((r) => r.json() as Promise<unknown>),
    request(`${base}/report`).then((r) => r.json() as Promise<unknown>),
    request(`${base}/graph`).then((r) => r.text()),
    getOptional<unknown>(`${base}/ranking`, (r) => r.json()),
    getOptional<unknown>(`${base}/advice`, (r) => r.json().catch(() => null)),
    getOptional<string>(`${base}/methods`, (r) => r.text()),
  ])
  return {
    audit: parseAuditJson(audit),
    report: parseReportJson(report),
    ranking: ranking === null ? null : parseRankingJson(ranking),
    advice: parseAdviceOrNull(advice),
    graph: parseJsonl<GraphEdge>(graph),
    methods: methods === null ? null : parseJsonl<MethodEdge>(methods),
  }
}
