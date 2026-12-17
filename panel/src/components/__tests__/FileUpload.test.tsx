import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import '@testing-library/jest-dom'
import FileUpload from '../FileUpload'
import { makeAdvice, makeAudit, makeEdge, makeReport, readFixture } from '../../lib/__tests__/fixtures'

function jsonFile(name: string, value: unknown) {
  return new File([JSON.stringify(value)], name, { type: 'application/json' })
}

const graphFile = () => new File([JSON.stringify(makeEdge({ client: 'A', server: 'B' })) + '\n'], 'graph.jsonl', { type: 'application/x-ndjson' })

test('renders the six file inputs with the real file names', () => {
  render(<FileUpload onLoad={vi.fn()} />)
  expect(screen.getByLabelText(/audit\.json \(required\)/)).toBeInTheDocument()
  expect(screen.getByLabelText(/report\.json \(required\)/)).toBeInTheDocument()
  expect(screen.getByLabelText(/graph\.jsonl \(required\)/)).toBeInTheDocument()
  expect(screen.getByLabelText(/ranking\.json \(optional\)/)).toBeInTheDocument()
  expect(screen.getByLabelText(/methods\.jsonl \(optional\)/)).toBeInTheDocument()
  expect(screen.getByLabelText(/advice\.json \(optional\)/)).toBeInTheDocument()
})

test('button is disabled until the three required files are chosen', async () => {
  const user = userEvent.setup()
  render(<FileUpload onLoad={vi.fn()} />)
  expect(screen.getByRole('button', { name: /load/i })).toBeDisabled()
  await user.upload(screen.getByLabelText(/audit\.json/), jsonFile('audit.json', makeAudit()))
  await user.upload(screen.getByLabelText(/report\.json/), jsonFile('report.json', makeReport()))
  expect(screen.getByRole('button', { name: /load/i })).toBeDisabled()
  await user.upload(screen.getByLabelText(/graph\.jsonl/), graphFile())
  expect(screen.getByRole('button', { name: /load/i })).toBeEnabled()
})

test('calls onLoad with a bundle when the required files are loaded', async () => {
  const user = userEvent.setup()
  const onLoad = vi.fn()
  render(<FileUpload onLoad={onLoad} />)

  await user.upload(screen.getByLabelText(/audit\.json/), jsonFile('audit.json', makeAudit({ couplingFactor: 0.5 })))
  await user.upload(screen.getByLabelText(/report\.json/), jsonFile('report.json', makeReport()))
  await user.upload(screen.getByLabelText(/graph\.jsonl/), graphFile())
  await user.click(screen.getByRole('button', { name: /load/i }))

  expect(onLoad).toHaveBeenCalledTimes(1)
  expect(onLoad).toHaveBeenCalledWith({
    audit: expect.objectContaining({ couplingFactor: 0.5 }),
    report: expect.objectContaining({ repoPath: 'HikariCP' }),
    ranking: null,
    advice: null,
    graph: [expect.objectContaining({ client: 'A', server: 'B' })],
    methods: null,
  })
})

test('parses the optional advice file when given', async () => {
  const user = userEvent.setup()
  const onLoad = vi.fn()
  render(<FileUpload onLoad={onLoad} />)
  await user.upload(screen.getByLabelText(/audit\.json/), jsonFile('audit.json', makeAudit()))
  await user.upload(screen.getByLabelText(/report\.json/), jsonFile('report.json', makeReport()))
  await user.upload(screen.getByLabelText(/graph\.jsonl/), graphFile())
  await user.upload(screen.getByLabelText(/advice\.json/), jsonFile('advice.json', makeAdvice({ repo: 'acme/svc' })))
  await user.click(screen.getByRole('button', { name: /load/i }))

  expect(onLoad.mock.calls[0][0].advice.repo).toBe('acme/svc')
})

test('parses the optional ranking and methods files when given', async () => {
  const user = userEvent.setup()
  const onLoad = vi.fn()
  render(<FileUpload onLoad={onLoad} />)

  await user.upload(screen.getByLabelText(/audit\.json/), jsonFile('audit.json', makeAudit()))
  await user.upload(screen.getByLabelText(/report\.json/), jsonFile('report.json', makeReport()))
  await user.upload(screen.getByLabelText(/graph\.jsonl/), graphFile())
  await user.upload(screen.getByLabelText(/ranking\.json/), new File([readFixture('ranking.json')], 'ranking.json'))
  await user.upload(screen.getByLabelText(/methods\.jsonl/), new File([JSON.stringify({ client: 'A', server: 'B', caller: '<no-enclosing-callable>', callee: 'B.m()' }) + '\n'], 'methods.jsonl'))
  await user.click(screen.getByRole('button', { name: /load/i }))

  const bundle = onLoad.mock.calls[0]![0]
  expect(bundle.ranking.status).toBe('RANKED')
  expect(bundle.methods).toHaveLength(1)
})

test('shows an error if a file does not parse', async () => {
  const user = userEvent.setup()
  render(<FileUpload onLoad={vi.fn()} />)

  await user.upload(screen.getByLabelText(/audit\.json/), new File(['{not json'], 'audit.json'))
  await user.upload(screen.getByLabelText(/report\.json/), jsonFile('report.json', makeReport()))
  await user.upload(screen.getByLabelText(/graph\.jsonl/), graphFile())
  await user.click(screen.getByRole('button', { name: /load/i }))

  expect(screen.getByRole('alert')).toHaveTextContent(/error/i)
})

test('names the bad line of graph.jsonl', async () => {
  const user = userEvent.setup()
  render(<FileUpload onLoad={vi.fn()} />)

  await user.upload(screen.getByLabelText(/audit\.json/), jsonFile('audit.json', makeAudit()))
  await user.upload(screen.getByLabelText(/report\.json/), jsonFile('report.json', makeReport()))
  await user.upload(screen.getByLabelText(/graph\.jsonl/), new File(['{}\n{broken'], 'graph.jsonl'))
  await user.click(screen.getByRole('button', { name: /load/i }))

  expect(screen.getByRole('alert')).toHaveTextContent('Invalid JSON on line 2')
})
