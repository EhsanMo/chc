import type { PatternInstance } from '../types/contract.gen.js'
import { classOf, packageOf } from '../lib/aggregations.js'

interface PatternTableProps {
  patterns: PatternInstance[]
}

/** One row per (pattern instance, role, class). */
export default function PatternTable({ patterns }: PatternTableProps) {
  const rows = patterns.flatMap((p, i) =>
    Object.entries(p.roles).flatMap(([role, fqns]) =>
      fqns.map((fqn) => ({ key: `${i}-${role}-${fqn}`, type: p.type, role, fqn })),
    ),
  )
  return (
    <div className="scroll">
      <table className="tbl">
        <thead>
          <tr>
            <th scope="col">Pattern</th>
            <th scope="col">Role</th>
            <th scope="col">Class</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => {
            const pkg = packageOf(r.fqn)
            return (
              <tr key={r.key}>
                <td>{r.type}</td>
                <td>{r.role}</td>
                <td>
                  <span className="mono" title={r.fqn}>
                    {pkg && <span className="pk">{`${pkg}.`}</span>}
                    {classOf(r.fqn)}
                  </span>
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}
