import { FileDown, LoaderCircle } from 'lucide-react'
import { useReportDownload } from '../hooks/useReportDownload'

export function ReportDownloadButton({
  id,
  boxId,
  compact = false,
}: {
  id: string
  boxId: string
  compact?: boolean
}) {
  const { pending, error, download } = useReportDownload(id)
  return (
    <div className="report-download">
      <button
        type="button"
        className={`button ${compact ? 'ghost report-button-compact' : 'secondary'}`}
        disabled={pending}
        aria-busy={pending}
        aria-label={`${pending ? 'Generando PDF' : 'Descargar PDF'} del producto ${boxId}, ${id}`}
        onClick={() => void download()}
      >
        {pending ? (
          <LoaderCircle size={17} className="spin" aria-hidden="true" />
        ) : (
          <FileDown size={17} aria-hidden="true" />
        )}
        {pending ? (
          <span role="status">Generando PDF…</span>
        ) : compact ? (
          'PDF'
        ) : (
          'Descargar PDF'
        )}
      </button>
      {error && (
        <p className="report-error" role="alert">
          {error}
        </p>
      )}
    </div>
  )
}
