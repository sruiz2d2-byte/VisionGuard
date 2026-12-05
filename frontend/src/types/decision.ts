export type DecisionStatus =
  'WAITING_NOTIFICATION' | 'PENDING' | 'ACCEPTED' | 'REJECTED' | 'AUTO_REJECTED'
export type DecisionAvailability =
  'REGISTERED' | 'NOT_REQUIRED' | 'NOT_REGISTERED'
export interface InspectionDecision {
  id: string
  inspectionId: string
  notificationId: string
  status: DecisionStatus
  responseTimeoutSeconds: number
  createdAt: string
  startedAt: string | null
  deadlineAt: string | null
  decidedAt: string | null
}
export interface DecisionLookup {
  availability: DecisionAvailability
  decision: InspectionDecision | null
  serverNow: string
}
export interface AlertSettings {
  recipient: string
  responseTimeoutSeconds: number
}
