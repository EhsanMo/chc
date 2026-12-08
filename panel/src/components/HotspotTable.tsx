import type { Hotspot } from '../types/contract.gen.js'

interface HotspotTableProps {
  hotspots: Hotspot[]
}

export default function HotspotTable({ hotspots }: HotspotTableProps) {
  return (
    <table className="tbl">
      <thead>
        <tr>
          <th scope="col">Type</th>
          <th scope="col">Members</th>
        </tr>
      </thead>
      <tbody>
        {hotspots.map((h, i) => (
          <tr key={i}>
            <td>{h.type}</td>
            <td className="wrap">{h.members.join(', ')}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
