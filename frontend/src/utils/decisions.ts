import type {
  AlertSettings,
  DecisionLookup,
  DecisionStatus,
} from '../types/decision'

export const responseDurations = [
  { seconds: 60, label: '1 minuto' },
  { seconds: 300, label: '5 minutos' },
  { seconds: 1800, label: '30 minutos' },
  { seconds: 3600, label: '1 hora' },
  { seconds: 86400, label: '24 horas' },
  { seconds: 259200, label: '3 días' },
] as const
export const decisionLabels: Record<DecisionStatus, string> = {
  WAITING_NOTIFICATION: 'Esperando notificación',
  PENDING: 'Pendiente de decisión',
  ACCEPTED: 'Aceptada',
  REJECTED: 'Rechazada',
  AUTO_REJECTED: 'Rechazada automáticamente',
}
export const isTerminal = (status?: DecisionStatus) =>
  status === 'ACCEPTED' || status === 'REJECTED' || status === 'AUTO_REJECTED'

export function validateAlertSettings(settings: AlertSettings) {
  if (
    !settings.recipient.trim() ||
    settings.recipient.trim().length > 320 ||
    !/^[^\s@<>;,]+@[^\s@<>;,]+$/.test(settings.recipient.trim())
  )
    return 'Introduce un único correo destinatario válido.'
  if (
    !responseDurations.some(
      (option) => option.seconds === settings.responseTimeoutSeconds,
    )
  )
    return 'Selecciona uno de los seis plazos permitidos.'
  return null
}

export function formatRemaining(milliseconds: number) {
  const seconds = Math.max(0, Math.ceil(milliseconds / 1000))
  const days = Math.floor(seconds / 86400)
  const hours = Math.floor((seconds % 86400) / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  const pad = (value: number) => String(value).padStart(2, '0')
  const clock = `${pad(minutes)}:${pad(seconds % 60)}`
  return days
    ? `${days} ${days === 1 ? 'día' : 'días'} ${pad(hours)}:${clock}`
    : hours
      ? `${pad(hours)}:${clock}`
      : clock
}

export function isDecisionLookup(value: unknown): value is DecisionLookup {
  if (!value || typeof value !== 'object') return false
  const data = value as Partial<DecisionLookup>
  if (
    typeof data.serverNow !== 'string' ||
    !Number.isFinite(Date.parse(data.serverNow))
  )
    return false
  if (
    data.availability === 'NOT_REQUIRED' ||
    data.availability === 'NOT_REGISTERED'
  )
    return data.decision === null
  const decision = data.decision
  const validDate = (date: unknown) =>
    typeof date === 'string' && Number.isFinite(Date.parse(date))
  if (
    data.availability !== 'REGISTERED' ||
    !decision ||
    typeof decision.status !== 'string' ||
    !Object.hasOwn(decisionLabels, decision.status) ||
    typeof decision.id !== 'string' ||
    typeof decision.inspectionId !== 'string' ||
    typeof decision.notificationId !== 'string' ||
    !responseDurations.some(
      (option) => option.seconds === decision.responseTimeoutSeconds,
    ) ||
    !validDate(decision.createdAt)
  )
    return false
  if (decision.status === 'WAITING_NOTIFICATION')
    return (
      decision.startedAt === null &&
      decision.deadlineAt === null &&
      decision.decidedAt === null
    )
  return (
    validDate(decision.startedAt) &&
    validDate(decision.deadlineAt) &&
    (isTerminal(decision.status)
      ? validDate(decision.decidedAt)
      : decision.decidedAt === null)
  )
}
