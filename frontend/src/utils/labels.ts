import type {
  DefectType,
  PreliminaryStatus,
  Severity,
} from '../types/inspection'

export const statusLabels: Record<PreliminaryStatus, string> = {
  NO_VISIBLE_DEFECTS: 'Sin defectos visibles',
  DEFECTS_DETECTED: 'Con defectos',
  NOT_EVALUABLE: 'No evaluable',
}
export const severityLabels: Record<Severity, string> = {
  NONE: 'Sin gravedad',
  LOW: 'Baja',
  MEDIUM: 'Media',
  HIGH: 'Alta',
  UNKNOWN: 'No determinada',
}
export const defectLabels: Record<DefectType, string> = {
  DENT: 'Abolladura',
  TEAR: 'Rotura',
  DEFORMATION: 'Deformación',
  OPEN_PACKAGING: 'Embalaje abierto',
  LABEL_ISSUE: 'Problema de etiqueta',
}
export const severityColors: Record<Severity, string> = {
  NONE: 'var(--success)',
  LOW: 'var(--primary)',
  MEDIUM: 'var(--warning)',
  HIGH: 'var(--danger)',
  UNKNOWN: 'var(--text-muted)',
}
