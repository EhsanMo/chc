import { act, render, screen, within } from '@testing-library/react'
import '@testing-library/jest-dom'
import userEvent from '@testing-library/user-event'
import App from './App'
import { makeAudit, makeEdge, makeReport } from './lib/__tests__/fixtures'

beforeEach(() => {
  window.history.pushState({}, '', '/')
  // The home page lists previous analyses on mount; no chc serve in tests.
  vi.stubGlobal('fetch', vi.fn(async () => new Response('[]', { status: 200 })))
})

afterEach(() => {
  vi.unstubAllGlobals()
})

async function renderApp() {
  await act(async () => {
    render(<App />)
  })
}

/** Opens the output-directory disclosure that reveals FileUpload. */
async function openOutputDirectory(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: 'Open an output directory' }))
}

test('the empty home page shows the analysis entry, and FileUpload only after opening the output directory', async () => {
  const user = userEvent.setup()
  await renderApp()
  expect(screen.getByRole('heading', { name: 'Repositories' })).toBeInTheDocument()
  expect(screen.getByRole('heading', { name: 'No analyses yet' })).toBeInTheDocument()
  expect(screen.getByLabelText('Local directory or git URL')).toBeInTheDocument()
  expect(screen.queryByLabelText(/audit\.json/)).not.toBeInTheDocument()

  await openOutputDirectory(user)
  expect(screen.getByRole('heading', { name: 'Load output files' })).toBeInTheDocument()
  expect(screen.getByLabelText(/audit\.json/)).toBeInTheDocument()
  expect(screen.getByLabelText(/report\.json/)).toBeInTheDocument()
  expect(screen.getByLabelText(/graph\.jsonl/)).toBeInTheDocument()
})

test('uploading the required files opens the shell at /local with Overview', async () => {
  const user = userEvent.setup()
  await renderApp()
  await openOutputDirectory(user)

  await user.upload(screen.getByLabelText(/audit\.json/), new File([JSON.stringify(makeAudit())], 'audit.json', { type: 'application/json' }))
  await user.upload(screen.getByLabelText(/report\.json/), new File([JSON.stringify(makeReport())], 'report.json', { type: 'application/json' }))
  await user.upload(screen.getByLabelText(/graph\.jsonl/), new File([JSON.stringify(makeEdge()) + '\n'], 'graph.jsonl'))
  await user.click(screen.getByRole('button', { name: /load/i }))

  expect(window.location.pathname).toBe('/local')
  const nav = await screen.findByRole('navigation', { name: 'Sections' })
  expect(within(nav).getByRole('link', { name: 'Overview' })).toHaveAttribute('aria-current', 'page')
  expect(within(nav).getByRole('link', { name: 'Packages' })).toBeInTheDocument()
  expect(screen.getByText('Loaded from files')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Re-analyze' })).not.toBeInTheDocument()
  expect(screen.queryByLabelText(/graph\.jsonl/)).not.toBeInTheDocument()
})

test('/local without loaded files goes back home', async () => {
  window.history.pushState({}, '', '/local/packages')
  await renderApp()
  expect(window.location.pathname).toBe('/')
  expect(screen.getByLabelText('Local directory or git URL')).toBeInTheDocument()
})

test('an unknown path goes home', async () => {
  window.history.pushState({}, '', '/no/such/page')
  await renderApp()
  expect(window.location.pathname).toBe('/')
  expect(screen.getByLabelText('Local directory or git URL')).toBeInTheDocument()
})
