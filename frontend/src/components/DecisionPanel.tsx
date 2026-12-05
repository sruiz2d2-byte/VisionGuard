import {
  CheckCircle2,
  Clock3,
  LoaderCircle,
  ShieldCheck,
  XCircle,
} from 'lucide-react'
import { useInspectionDecision } from '../hooks/useInspectionDecision'
import { decisionLabels, formatRemaining, isTerminal } from '../utils/decisions'
import { formatDate, localTimezone } from '../utils/format'
import { NotificationStatus } from './NotificationStatus'

export function DecisionPanel({ id }: { id: string }) {
  const state = useInspectionDecision(id)
  const {
    data,
    loading,
    syncing,
    submitting,
    uncertain,
    remainingMs,
    error,
    notice,
  } = state
  const decision = data?.decision
  const status = decision?.status
  const pending = status === 'PENDING'
  const expired = pending && remainingMs === 0
  const blocked =
    !pending ||
    remainingMs === null ||
    remainingMs <= 0 ||
    syncing ||
    submitting ||
    uncertain ||
    Boolean(error)
  const Icon =
    status === 'ACCEPTED'
      ? CheckCircle2
      : status === 'REJECTED'
        ? XCircle
        : status
          ? Clock3
          : ShieldCheck
  const decide = (value: 'ACCEPTED' | 'REJECTED') => {
    if (
      !blocked &&
      window.confirm('Esta decisión es definitiva. ¿Deseas continuar?')
    )
      void state.decide(value)
  }
  return (
    <section
      className={`panel decision-panel decision-${status ?? data?.availability ?? 'loading'}`}
      aria-label="Decisión de calidad"
    >
      <div className="panel-heading">
        <h2>Decisión de calidad</h2>
        <Icon size={23} aria-hidden="true" />
      </div>
      <div className="decision-body">
        {loading ? (
          <p role="status">
            <LoaderCircle className="spin" size={18} /> Consultando decisión…
          </p>
        ) : (
          data && (
            <>
              <h3 className="decision-title">
                {data.availability === 'NOT_REQUIRED'
                  ? 'No requiere decisión'
                  : data.availability === 'NOT_REGISTERED'
                    ? 'Sin ciclo de decisión registrado'
                    : status && decisionLabels[status]}
              </h3>
              {status === 'WAITING_NOTIFICATION' && (
                <p>
                  El plazo todavía no ha comenzado. Un correo fallido o de envío
                  incierto no inicia el temporizador.
                </p>
              )}
              {pending && decision && (
                <>
                  <div
                    className="decision-countdown"
                    role="timer"
                    aria-label="Tiempo restante"
                    aria-live="off"
                  >
                    {formatRemaining(remainingMs ?? 0)}
                  </div>
                  <progress
                    className="decision-progress"
                    max={decision.responseTimeoutSeconds * 1000}
                    value={Math.min(
                      decision.responseTimeoutSeconds * 1000,
                      remainingMs ?? 0,
                    )}
                    aria-label="Plazo restante"
                  />
                  {decision.deadlineAt && (
                    <p className="subtle">
                      Fecha límite:{' '}
                      <time dateTime={decision.deadlineAt}>
                        {formatDate(decision.deadlineAt)}
                      </time>{' '}
                      · {localTimezone}
                    </p>
                  )}
                  <p className="subtle">
                    Si vence el plazo sin una decisión, la inspección se
                    rechazará automáticamente.
                  </p>
                  {expired && (
                    <p role="status" className="decision-checking">
                      <LoaderCircle className="spin" size={17} /> Comprobando
                      vencimiento con el servidor…
                    </p>
                  )}
                  <div className="decision-actions">
                    <button
                      className="button decision-accept"
                      disabled={blocked}
                      onClick={() => decide('ACCEPTED')}
                    >
                      <CheckCircle2 size={18} />
                      Aceptar
                    </button>
                    <button
                      className="button decision-reject"
                      disabled={blocked}
                      onClick={() => decide('REJECTED')}
                    >
                      <XCircle size={18} />
                      Rechazar
                    </button>
                    {submitting && (
                      <span role="status">
                        <LoaderCircle className="spin" size={17} />
                        Procesando decisión…
                      </span>
                    )}
                  </div>
                </>
              )}
              {(status === 'ACCEPTED' || status === 'REJECTED') &&
                decision?.decidedAt && (
                  <p>
                    Fecha de decisión:{' '}
                    <time dateTime={decision.decidedAt}>
                      {formatDate(decision.decidedAt)}
                    </time>{' '}
                    · {localTimezone}
                  </p>
                )}
              {status === 'AUTO_REJECTED' && (
                <>
                  <p>Venció el plazo de respuesta.</p>
                  {decision?.deadlineAt && (
                    <p>
                      Fecha límite original:{' '}
                      <time dateTime={decision.deadlineAt}>
                        {formatDate(decision.deadlineAt)}
                      </time>{' '}
                      · {localTimezone}
                    </p>
                  )}
                  {decision?.decidedAt && (
                    <p className="subtle">
                      Rechazo registrado:{' '}
                      <time dateTime={decision.decidedAt}>
                        {formatDate(decision.decidedAt)}
                      </time>{' '}
                      · {localTimezone}
                    </p>
                  )}
                </>
              )}
            </>
          )
        )}
        {error && (
          <p className="field-error" role="alert">
            {error}
            {uncertain &&
              ' No intentes otra decisión hasta confirmar el estado actual.'}
          </p>
        )}
        {notice && (
          <p role="status" className="decision-notice">
            {notice}
          </p>
        )}
        {(!data ||
          status === 'PENDING' ||
          status === 'WAITING_NOTIFICATION' ||
          error) && (
          <button
            className="button secondary decision-refresh"
            disabled={syncing || submitting}
            onClick={() => void state.refresh()}
          >
            {syncing ? 'Sincronizando…' : 'Actualizar decisión'}
          </button>
        )}
        <NotificationStatus id={id} embedded poll={!isTerminal(status)} />
      </div>
    </section>
  )
}
