import { useCallback, useEffect } from 'react'
import { Mail } from 'lucide-react'
import { useApiQuery } from '../hooks/useApiQuery'
import { inspectionsApi } from '../services/api'
import { formatDate, localTimezone } from '../utils/format'
import type { InspectionNotification } from '../types/inspection'

const labels: Record<InspectionNotification['status'], string> = {
  PENDING: 'Pendiente',
  SENDING: 'Enviando',
  SENT: 'Correo enviado',
  FAILED: 'Error de envío',
  UNCERTAIN: 'Envío incierto',
  NONE: 'Sin notificación',
}

export function NotificationStatus({
  id,
  embedded = false,
  poll = true,
}: {
  id: string
  embedded?: boolean
  poll?: boolean
}) {
  const notification = useApiQuery(
    useCallback((signal) => inspectionsApi.notification(id, signal), [id]),
  )
  const { data, error, loading, retry } = notification
  useEffect(() => {
    if (
      !poll ||
      !data ||
      !['PENDING', 'SENDING', 'FAILED'].includes(data.status)
    )
      return
    const timer = window.setTimeout(retry, 10000)
    return () => window.clearTimeout(timer)
  }, [data, retry, poll])

  return (
    <aside
      className={
        embedded
          ? 'notification-status notification-inline'
          : 'panel notification-status'
      }
      aria-label="Notificación por correo"
    >
      <Mail size={18} aria-hidden="true" />
      <div aria-live="polite">
        <span className="meta-label">Notificación automática</span>
        {loading ? (
          <p>Consultando notificación…</p>
        ) : error ? (
          <p>No se pudo consultar la notificación.</p>
        ) : data ? (
          <>
            <p>
              <strong>{labels[data.status]}</strong>
            </p>
            {data.status === 'SENT' && (
              <p className="subtle">
                {data.sentAt && (
                  <time dateTime={data.sentAt}>
                    {formatDate(data.sentAt)} · {localTimezone}.{' '}
                  </time>
                )}
                Aceptado por el servidor SMTP; no confirma recepción ni lectura.
              </p>
            )}
            {data.status === 'UNCERTAIN' && (
              <p className="subtle">
                Requiere revisión antes de intentar otro envío.
              </p>
            )}
          </>
        ) : null}
      </div>
      <button className="button secondary" onClick={retry} disabled={loading}>
        {embedded ? 'Actualizar correo' : 'Actualizar estado'}
      </button>
    </aside>
  )
}
