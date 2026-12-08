import type { MethodGroup } from "../lib/graphModel.js";

/** Call sites grouped by caller; each caller lists the server methods it calls. */
export function MethodCallTable({ rows }: { rows: MethodGroup[] }) {
  return (
    <div className="scroll">
      <table className="tbl" aria-label="Method call sites">
        <thead>
          <tr>
            <th>Caller</th>
            <th>Callees</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.caller}>
              <td className="mono">{r.label}</td>
              <td className="mono">
                {r.callees.map((c) => (
                  <div key={c}>{c}</div>
                ))}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
