import type {
  DefectType,
  PreliminaryStatus,
  Severity,
  ProductType,
} from './inspection'
import type { DecisionStatus } from './decision'

export type AssistantIntent =
  | 'INSPECTION_COUNT'
  | 'INSPECTION_SEARCH'
  | 'INSPECTION_DETAIL'
  | 'INSPECTION_STATUS_BREAKDOWN'
  | 'SEVERITY_BREAKDOWN'
  | 'DEFECT_COUNT'
  | 'DEFECT_TYPE_BREAKDOWN'
  | 'DEFECT_SEARCH'
  | 'DECISION_COUNT'
  | 'DECISION_BREAKDOWN'
  | 'DECISION_SEARCH'
  | 'PERIOD_COMPARISON'
  | 'PRODUCT_COMPARISON'
  | 'QUALITY_OVERVIEW'
  | 'CLARIFICATION'
  | 'OUT_OF_SCOPE'
  | 'DOCUMENT_QUERY'
  | 'HYBRID_QUERY'
export type AssistantDecision =
  DecisionStatus | 'NOT_REQUIRED' | 'NOT_REGISTERED'
export interface AssistantFilters {
  productType?: ProductType | null
  boxId: string | null
  inspectionId: string | null
  status: PreliminaryStatus | null
  severity: Severity | null
  defectType: DefectType | null
  defectSeverity: Severity | null
  decisions: AssistantDecision[]
  expired: boolean | null
}
export interface AssistantPlan {
  intent: AssistantIntent
  filters: AssistantFilters
  dates: {
    range:
      | 'ALL_TIME'
      | 'TODAY'
      | 'YESTERDAY'
      | 'THIS_WEEK'
      | 'LAST_WEEK'
      | 'THIS_MONTH'
      | 'LAST_MONTH'
      | 'LAST_DAYS'
      | 'CUSTOM'
    days: number | null
    from: string | null
    to: string | null
  }
  limit: number
  presentation: 'SUMMARY' | 'TREND' | 'RECOMMENDATIONS'
  followUp: boolean
  knowledge?: { query: string; documentIds: string[] } | null
}
export interface AssistantContext {
  version: 1
  plan: AssistantPlan
}
export interface AssistantRequest {
  question: string
  context?: AssistantContext | null
  history?: { role: 'user' | 'assistant'; content: string }[]
}
export interface AssistantPeriod {
  from: string | null
  toExclusive: string
  label: string
  timeZone: string
}
export interface AssistantResponse {
  answer: string
  intent: AssistantIntent
  visualization: {
    type: 'bar' | 'donut' | 'line'
    title: string
    points: { key: string; label: string; value: number }[]
  } | null
  metrics: { key: string; label: string; value: number; unit: string }[]
  relatedInspections: {
    inspectionId: string
    boxId: string
    productType?: ProductType
    analyzedAt: string
    preliminaryStatus: PreliminaryStatus
    estimatedSeverity: Severity
    decision: AssistantDecision
    defectTypes: DefectType[]
    description: string
    recommendations: string[]
  }[]
  appliedFilters: AssistantFilters
  period: AssistantPeriod | null
  context: AssistantContext | null
  warnings: string[]
  comparison: {
    period: AssistantPeriod
    metrics: Record<string, number>
    defects: Record<string, number>
    defectChangePercentage: number | null
  } | null
  generatedAt: string
  sourceKind?: 'INSPECTIONS' | 'DOCUMENTS' | 'HYBRID' | 'NONE'
  sources?: DocumentSource[]
}
export interface DocumentSource {
  documentId: string
  documentName: string
  chunkId: string
  pageStart: number
  pageEnd: number
  /** Complete original passage, never shortened for presentation. Array position is citation [n]. */
  excerpt: string
  sourceType: 'QUALITY_MANUAL'
}
export type AssistantChatMessage =
  | { role: 'user'; text: string }
  | { role: 'assistant'; response: AssistantResponse }
