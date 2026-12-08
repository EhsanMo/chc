import { render, screen, within } from '@testing-library/react'
import '@testing-library/jest-dom'
import PatternTable from '../PatternTable'
import type { PatternInstance } from '../../types/contract.gen'

const mockPatterns: PatternInstance[] = [
  { type: 'SINGLETON', roles: { INSTANCE_HOLDER: ['com.example.A'] } },
  { type: 'STRATEGY', roles: { STRATEGY_IFACE: ['com.example.B'], CONCRETE_STRATEGY: ['com.example.C', 'com.example.D'] } },
]

test('renders one row per pattern, role and class', () => {
  render(<PatternTable patterns={mockPatterns} />)
  const rows = within(screen.getByRole('table')).getAllByRole('row').slice(1)
  expect(rows).toHaveLength(4)
  expect(within(rows[0]!).getAllByRole('cell')[0]).toHaveTextContent('SINGLETON')
  expect(within(rows[0]!).getAllByRole('cell')[1]).toHaveTextContent('INSTANCE_HOLDER')
  expect(screen.getByTitle('com.example.A')).toBeInTheDocument()
  expect(screen.getByTitle('com.example.B')).toBeInTheDocument()
  expect(screen.getByTitle('com.example.C')).toHaveTextContent('C')
  expect(screen.getByTitle('com.example.D')).toHaveTextContent('D')
})

test('has Pattern, Role and Class columns and no severity column', () => {
  render(<PatternTable patterns={mockPatterns} />)
  const headers = within(screen.getByRole('table')).getAllByRole('columnheader').map((h) => h.textContent)
  expect(headers).toEqual(['Pattern', 'Role', 'Class'])
  expect(screen.queryByText('Severity')).not.toBeInTheDocument()
})
