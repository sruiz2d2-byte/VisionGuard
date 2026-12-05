import { CheckCircle2, Clock3, CircleMinus, XCircle } from 'lucide-react'
import type { DecisionAvailability, DecisionStatus } from '../types/decision'
import { decisionLabels } from '../utils/decisions'

export function DecisionBadge({
  availability,
  status,
}: {
  availability: DecisionAvailability
  status: DecisionStatus | null
}) {
  const label =
    availability === 'NOT_REQUIRED'
      ? 'No requiere decisión'
      : availability === 'NOT_REGISTERED'
        ? 'Sin ciclo registrado'
        : status
          ? decisionLabels[status]
          : 'Sin ciclo registrado'
  const Icon =
    status === 'ACCEPTED'
      ? CheckCircle2
      : status === 'REJECTED' || status === 'AUTO_REJECTED'
        ? XCircle
        : status
          ? Clock3
          : CircleMinus
  return (
    <span className={`badge decision-badge decision-${status ?? availability}`}>
      <Icon size={14} aria-hidden="true" />
      {status === 'PENDING' ? 'Pendiente' : label}
    </span>
  )
}
