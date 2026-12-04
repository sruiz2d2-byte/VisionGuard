import { CircleAlert, CircleCheck, CircleHelp } from 'lucide-react'
import type { PreliminaryStatus, Severity } from '../types/inspection'
import { severityLabels, statusLabels } from '../utils/labels'

export function StatusBadge({ value }: { value: PreliminaryStatus }) {
  const Icon =
    value === 'NO_VISIBLE_DEFECTS'
      ? CircleCheck
      : value === 'DEFECTS_DETECTED'
        ? CircleAlert
        : CircleHelp
  return (
    <span className={`badge status-${value}`}>
      <Icon size={14} aria-hidden="true" />
      {statusLabels[value] ?? 'Estado desconocido'}
    </span>
  )
}
export function SeverityBadge({ value }: { value: Severity }) {
  return (
    <span className={`badge severity-${value}`}>
      {severityLabels[value] ?? 'No determinada'}
    </span>
  )
}
