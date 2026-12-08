import type { Job, JobStatus } from '../../services/api'
import { filterRepos, groupRepos, latestFactor, repoName, statusLabel, trendOf } from '../repos'

function job(id: string, source: string, status: JobStatus, finishedAt: string | null, createdAt = '2026-11-01T09:00:00Z'): Job {
  return { id, source, status, error: null, createdAt, finishedAt }
}

test('repoName takes the last path segment without a trailing .git or slash', () => {
  expect(repoName('/home/user/src/commons-lang/')).toBe('commons-lang')
  expect(repoName('https://github.com/acme/tiny-lib.git')).toBe('tiny-lib')
  expect(repoName('https://github.com/acme/tiny-lib.git/')).toBe('tiny-lib')
  expect(repoName('C:\\src\\proj')).toBe('proj')
  expect(repoName('/')).toBe('/')
})

test('statusLabel maps every job status', () => {
  expect(statusLabel('DONE')).toBe('Done')
  expect(statusLabel('FAILED')).toBe('Failed')
  expect(statusLabel('CANCELLED')).toBe('Cancelled')
  expect(statusLabel('QUEUED')).toBe('Running')
  expect(statusLabel('CLONING')).toBe('Running')
  expect(statusLabel('ANALYZING')).toBe('Running')
})

test('groupRepos groups by source with runs newest first and the newest run as latest', () => {
  const jobs = [
    job('a1', '/repos/alpha', 'DONE', '2026-11-02T10:00:00Z'),
    job('a2', '/repos/alpha', 'FAILED', '2026-11-05T10:00:00Z'),
    job('a3', '/repos/alpha', 'DONE', '2026-11-03T10:00:00Z'),
    job('b1', 'https://github.com/acme/beta.git', 'DONE', '2026-11-04T10:00:00Z'),
  ]
  const [first, second] = groupRepos(jobs)

  expect(first!.source).toBe('/repos/alpha')
  expect(first!.name).toBe('alpha')
  expect(first!.runs.map((r) => r.id)).toEqual(['a2', 'a3', 'a1'])
  expect(first!.doneRuns.map((r) => r.id)).toEqual(['a3', 'a1'])
  expect(first!.latest.id).toBe('a2')

  expect(second!.name).toBe('beta')
  expect(second!.latest.id).toBe('b1')
})

test('groupRepos sorts repositories by latest activity, using creation time while a run is unfinished', () => {
  const jobs = [
    job('old', '/repos/old', 'DONE', '2026-11-01T10:00:00Z'),
    job('running', '/repos/new', 'ANALYZING', null, '2026-11-09T08:00:00Z'),
    job('mid', '/repos/mid', 'DONE', '2026-11-05T10:00:00Z'),
  ]
  expect(groupRepos(jobs).map((r) => r.name)).toEqual(['new', 'mid', 'old'])
})

test('groupRepos on no jobs is empty', () => {
  expect(groupRepos([])).toEqual([])
})

test('trendOf lists known DONE factors oldest to newest and skips unknown or non-finite ones', () => {
  const [repo] = groupRepos([
    job('r3', '/repos/x', 'DONE', '2026-11-03T10:00:00Z'),
    job('r2', '/repos/x', 'DONE', '2026-11-02T10:00:00Z'),
    job('r1', '/repos/x', 'DONE', '2026-11-01T10:00:00Z'),
    job('f', '/repos/x', 'FAILED', '2026-11-04T10:00:00Z'),
  ])
  const factors = new Map([
    ['r3', 0.42],
    ['r2', Number.NaN],
    ['r1', 0.51],
  ])
  expect(trendOf(repo!, factors)).toEqual([0.51, 0.42])
  expect(trendOf(repo!, new Map())).toEqual([])
})

test('latestFactor gives the newest DONE factor and its change from the previous DONE run', () => {
  const [repo] = groupRepos([
    job('new', '/repos/x', 'DONE', '2026-11-03T10:00:00Z'),
    job('old', '/repos/x', 'DONE', '2026-11-01T10:00:00Z'),
  ])
  expect(latestFactor(repo!, new Map([['new', 0.42], ['old', 0.44]]))).toEqual({ factor: 0.42, delta: expect.closeTo(-0.02, 10) })
})

test('latestFactor omits the delta with fewer than two known DONE factors, and never reports an unknown factor', () => {
  const [repo] = groupRepos([
    job('new', '/repos/x', 'DONE', '2026-11-03T10:00:00Z'),
    job('old', '/repos/x', 'DONE', '2026-11-01T10:00:00Z'),
  ])
  expect(latestFactor(repo!, new Map([['new', 0.42]]))).toEqual({ factor: 0.42, delta: null })
  expect(latestFactor(repo!, new Map([['old', 0.44]]))).toEqual({ factor: null, delta: null })

  const [single] = groupRepos([job('only', '/repos/y', 'DONE', '2026-11-03T10:00:00Z')])
  expect(latestFactor(single!, new Map([['only', 0.3]]))).toEqual({ factor: 0.3, delta: null })
})

test('latestFactor of a repository without DONE runs is empty', () => {
  const [repo] = groupRepos([job('bad', '/repos/z', 'FAILED', '2026-11-03T10:00:00Z')])
  expect(latestFactor(repo!, new Map())).toEqual({ factor: null, delta: null })
})

describe('filterRepos', () => {
  const repos = groupRepos([
    job('a', 'https://github.com/acme/Spring-Petclinic.git', 'DONE', '2026-11-03T10:00:00Z'),
    job('b', '/srv/work/legacy-billing', 'FAILED', '2026-11-02T10:00:00Z'),
    job('c', '/srv/work/cancelled-run', 'CANCELLED', '2026-11-01T10:00:00Z'),
  ])

  test('the query matches name or source, ignoring case', () => {
    expect(filterRepos(repos, 'petclinic', 'all').map((r) => r.name)).toEqual(['Spring-Petclinic'])
    expect(filterRepos(repos, 'SRV/WORK', 'all').map((r) => r.name)).toEqual(['legacy-billing', 'cancelled-run'])
    expect(filterRepos(repos, '   ', 'all')).toHaveLength(3)
  })

  test('the status filter uses the latest run status', () => {
    expect(filterRepos(repos, '', 'done').map((r) => r.name)).toEqual(['Spring-Petclinic'])
    expect(filterRepos(repos, '', 'failed').map((r) => r.name)).toEqual(['legacy-billing'])
    expect(filterRepos(repos, 'cancelled', 'failed')).toEqual([])
  })
})
