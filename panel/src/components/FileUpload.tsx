import { useState, type FormEvent } from 'react'
import type { Bundle } from '../types/bundle.js'
import type { GraphEdge, MethodEdge } from '../types/contract.gen.js'
import { parseAdviceJson, parseAuditJson, parseJsonl, parseRankingJson, parseReportJson } from '../lib/parseReport.js'

interface FileUploadProps {
  onLoad: (bundle: Bundle) => void
}

type FileKey = 'audit' | 'report' | 'graph' | 'ranking' | 'advice' | 'methods'

const FILES: { key: FileKey; label: string; accept: string; required: boolean }[] = [
  { key: 'audit', label: 'audit.json (required)', accept: '.json', required: true },
  { key: 'report', label: 'report.json (required)', accept: '.json', required: true },
  { key: 'graph', label: 'graph.jsonl (required)', accept: '.jsonl', required: true },
  { key: 'ranking', label: 'ranking.json (optional)', accept: '.json', required: false },
  { key: 'advice', label: 'advice.json (optional)', accept: '.json', required: false },
  { key: 'methods', label: 'methods.jsonl (optional)', accept: '.jsonl', required: false },
]

export default function FileUpload({ onLoad }: FileUploadProps) {
  const [files, setFiles] = useState<Record<FileKey, File | null>>({
    audit: null,
    report: null,
    graph: null,
    ranking: null,
    advice: null,
    methods: null,
  })
  const [error, setError] = useState<string | null>(null)

  const canLoad = files.audit !== null && files.report !== null && files.graph !== null

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    setError(null)
    try {
      const audit = parseAuditJson(JSON.parse(await files.audit!.text()))
      const report = parseReportJson(JSON.parse(await files.report!.text()))
      const graph = parseJsonl<GraphEdge>(await files.graph!.text())
      const ranking = files.ranking ? parseRankingJson(JSON.parse(await files.ranking.text())) : null
      const advice = files.advice ? parseAdviceJson(JSON.parse(await files.advice.text())) : null
      const methods = files.methods ? parseJsonl<MethodEdge>(await files.methods.text()) : null
      onLoad({ audit, report, ranking, advice, graph, methods })
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to parse files')
    }
  }

  return (
    <form onSubmit={handleSubmit}>
      <div style={{ display: 'flex', flexDirection: 'column', gap: '0.75rem', maxWidth: '400px' }}>
        {FILES.map((f) => (
          <div key={f.key} style={{ display: 'flex', flexDirection: 'column', gap: '0.25rem' }}>
            <label htmlFor={`${f.key}-file`}>{f.label}</label>
            <input
              id={`${f.key}-file`}
              type="file"
              accept={f.accept}
              onChange={(e) => {
                const file = e.target.files?.[0] ?? null
                setFiles((prev) => ({ ...prev, [f.key]: file }))
              }}
            />
          </div>
        ))}

        <button type="submit" disabled={!canLoad}>Load</button>

        {error && <div role="alert" style={{ color: 'red' }}>Error: {error}</div>}
      </div>
    </form>
  )
}
