import { render, screen } from '@testing-library/react'
import '@testing-library/jest-dom'
import HotspotTable from '../HotspotTable'
import type { Hotspot } from '../../types/contract.gen'

const mockHotspots: Hotspot[] = [
  { type: 'CROSSING', members: ['com.example.Foo', 'com.example.Bar'] },
  { type: 'PACKAGE_CYCLE', members: ['com.example.Baz'] },
]

test('renders rows from mock data', () => {
  render(<HotspotTable hotspots={mockHotspots} />)
  expect(screen.getByText('CROSSING')).toBeInTheDocument()
  expect(screen.getByText('com.example.Foo, com.example.Bar')).toBeInTheDocument()
  expect(screen.getByText('PACKAGE_CYCLE')).toBeInTheDocument()
  expect(screen.getByText('com.example.Baz')).toBeInTheDocument()
})
