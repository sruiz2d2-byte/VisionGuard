import { AlertCircle, Inbox, LoaderCircle, ShieldAlert } from 'lucide-react'
import type { ReactNode } from 'react'

export function Loading({
  children = 'Cargando información…',
}: {
  children?: ReactNode
}) {
  return (
    <div className="feedback" role="status">
      <LoaderCircle className="spin" size={25} />
      <span>{children}</span>
    </div>
  )
}
export function ErrorState({
  message,
  retry,
}: {
  message: string
  retry?: () => void
}) {
  return (
    <div className="feedback error-state" role="alert">
      <AlertCircle size={26} />
      <div>
        <strong>No se pudo completar la operación</strong>
        <p>{message}</p>
      </div>
      {retry && (
        <button className="button secondary" onClick={retry}>
          Reintentar
        </button>
      )}
    </div>
  )
}
export function EmptyState({
  title = 'Sin resultados',
  children,
  compact = false,
}: {
  title?: string
  children?: ReactNode
  compact?: boolean
}) {
  return (
    <div className={`feedback empty-state${compact ? ' compact' : ''}`}>
      <Inbox size={32} />
      <strong>{title}</strong>
      {children && <p>{children}</p>}
    </div>
  )
}
export function AiNotice() {
  return (
    <aside className="notice">
      <ShieldAlert size={20} aria-hidden="true" />
      <p>
        <strong>Inspección preliminar asistida por IA.</strong> Los resultados
        se basan en lo visible en la fotografía y no sustituyen una revisión
        humana.
      </p>
    </aside>
  )
}
