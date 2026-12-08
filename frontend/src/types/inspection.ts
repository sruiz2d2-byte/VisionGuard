export type ProductType = 'BOX' | 'USB_CABLE'

export type PreliminaryStatus =
  'NO_VISIBLE_DEFECTS' | 'DEFECTS_DETECTED' | 'NOT_EVALUABLE'
export type Severity = 'NONE' | 'LOW' | 'MEDIUM' | 'HIGH' | 'UNKNOWN'
export type DefectType =
  | 'DENT'
  | 'TEAR'
  | 'DEFORMATION'
  | 'OPEN_PACKAGING'
  | 'LABEL_ISSUE'
  | 'INSULATION_DAMAGE'
  | 'EXPOSED_WIRES'
  | 'CONNECTOR_DAMAGE'
  | 'STRAIN_RELIEF_DAMAGE'
  | 'VISIBLE_CORROSION'
  | 'CABLE_CUT'

export interface Defect {
  type: DefectType
  estimatedSeverity: Severity
  approximateLocation: string
  description: string
}

import type { DecisionAvailability, DecisionStatus } from './decision'

export interface InspectionIdentity {
  productType: ProductType
  productId?: string
  inspectionId: string
  boxId: string
  analyzedAt: string
  preliminaryStatus: PreliminaryStatus
  estimatedSeverity: Severity
  imagePath: string | null
  aiModel: string | null
}

export interface InspectionSummary extends InspectionIdentity {
  decisionAvailability: DecisionAvailability
  decisionStatus: DecisionStatus | null
}

export interface InspectionResponse extends Omit<
  InspectionIdentity,
  'aiModel'
> {
  defects: Defect[]
  description: string
  recommendations: string[]
}

export interface InspectionDetail extends InspectionResponse {
  aiModel: string | null
}

export interface InspectionNotification {
  status: 'PENDING' | 'SENDING' | 'SENT' | 'FAILED' | 'UNCERTAIN' | 'NONE'
  sentAt: string | null
}

export interface InspectionPage {
  content: InspectionSummary[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export interface InspectionStats {
  totalInspections: number
  noVisibleDefects: number
  defectsDetected: number
  notEvaluable: number
  totalDefects: number
  inspectionsBySeverity: Record<Severity, number>
  defectsByType: Partial<Record<DefectType, number>>
  defectivePercentage: number
  dailyEvolution: { date: string; totalInspections: number }[]
}

export interface InspectionFilters {
  productType?: ProductType | ''
  boxId?: string
  preliminaryStatus?: PreliminaryStatus | ''
  estimatedSeverity?: Severity | ''
  from?: string
  to?: string
}

export interface DateFilters {
  from: string
  to: string
}
