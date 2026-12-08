import type { ReactNode } from 'react'
import { renderHook } from '@testing-library/react'
import '@testing-library/jest-dom'
import { RunContext, useRunLink } from '../RunContext'

test('useRunLink prefixes the run base to in-app paths', () => {
  const wrapper = ({ children }: { children: ReactNode }) => (
    <RunContext.Provider value={{ base: '/runs/job-1', jobId: 'job-1', job: null, runs: [] }}>{children}</RunContext.Provider>
  )
  const { result } = renderHook(() => useRunLink(), { wrapper })
  expect(result.current('/packages/com.example.pkgA')).toBe('/runs/job-1/packages/com.example.pkgA')
  expect(result.current('/')).toBe('/runs/job-1/')
})

test('useRunLink leaves paths unchanged without a run provider', () => {
  const { result } = renderHook(() => useRunLink())
  expect(result.current('/packages')).toBe('/packages')
})
