import { useState } from 'react'
import { useData } from '../context/DataContext'
import { METRICS_PAGE_SIZE, barPct, nextSort, pageRows, sortBy, type SortState } from '../lib/metricsView'
import { pageWindow } from '../lib/rankingView';
import { FilterBar, MetricBar, Pager, SortHeader } from '../components/MetricsControls'
import { MetricsTabs } from '../components/MetricsTabs'
import type { CoccPair } from '../types/contract.gen'

type Key = 'client' | 'server' | 'cocc'

const VALUE: Record<Key, (p: CoccPair) => string | number | null> = {
  client: (p) => p.client,
  server: (p) => p.server,
  cocc: (p) => p.cocc,
}

export default function CoCCPage() {
  const bundle = useData()
  const [sort, setSort] = useState<SortState<Key>>({ key: 'cocc', dir: 'desc' })
  const [filter, setFilter] = useState('')
  const [page, setPage] = useState(1)
  if (!bundle) return null

  const all = bundle.audit.coccPairs
  const q = filter.trim().toLowerCase()
  const filtered = q
    ? all.filter((p) => p.client.toLowerCase().includes(q) || p.server.toLowerCase().includes(q))
    : all
  const sorted = sortBy(filtered, VALUE[sort.key], sort.dir)
  const win = pageWindow(sorted.length, page, METRICS_PAGE_SIZE)
  const visible = pageRows(sorted, win)

  const onSort = (key: Key) => setSort((s) => nextSort(s, key))
  const onFilter = (v: string) => {
    setFilter(v)
    setPage(1)
  }

  return (
    <div className="mt-stack">
      <MetricsTabs />
      <section className="panel" aria-labelledby="cocc-title">
        <header>
          <div>
            <h2 id="cocc-title">Conceptual coupling (CoCC)</h2>
            <p>
              Cosine similarity of TF-IDF vectors from identifiers and comments. Higher means more conceptually related.
            </p>
          </div>
        </header>
        <FilterBar label="Filter by class" value={filter} onChange={onFilter} />
        <div className="scroll">
          <table className="tbl">
            <thead>
              <tr>
                <SortHeader label="Client" sortKey="client" sort={sort} onSort={onSort} />
                <SortHeader label="Server" sortKey="server" sort={sort} onSort={onSort} />
                <SortHeader label="CoCC" sortKey="cocc" sort={sort} onSort={onSort} numeric />
              </tr>
            </thead>
            <tbody>
              {visible.map((p, i) => (
                <tr key={`${p.client}\t${p.server}\t${i}`}>
                  <td className="mono">{p.client}</td>
                  <td className="mono">{p.server}</td>
                  <td className="num">
                    <MetricBar
                      label={p.cocc === null ? '—' : p.cocc.toFixed(4)}
                      pct={barPct(p.cocc, 1)}
                      strong={p.cocc !== null && p.cocc > 0.5}
                    />
                  </td>
                </tr>
              ))}
              {visible.length === 0 && (
                <tr>
                  <td colSpan={3} className="mt-empty">
                    {all.length === 0 ? 'No CoCC pairs in this audit.json.' : 'No pairs match this filter.'}
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
        <Pager win={win} onPage={setPage} />
      </section>
    </div>
  )
}
