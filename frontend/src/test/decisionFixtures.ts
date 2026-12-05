import type { DecisionLookup, DecisionStatus } from '../types/decision'
import { inspection } from './fixtures'

export const serverTime = '2026-12-04T18:00:00.000Z'
export function decisionFixture(
  status: DecisionStatus = 'PENDING',
  remainingSeconds = 60,
): DecisionLookup {
  const start = new Date(
    Date.parse(serverTime) - (60 - remainingSeconds) * 1000,
  ).toISOString()
  return {
    availability: 'REGISTERED',
    serverNow: serverTime,
    decision: {
      id: '00000000-0000-4000-8000-000000000010',
      inspectionId: inspection.inspectionId,
      notificationId: '00000000-0000-4000-8000-000000000011',
      status,
      responseTimeoutSeconds: 60,
      createdAt: start,
      startedAt: status === 'WAITING_NOTIFICATION' ? null : start,
      deadlineAt:
        status === 'WAITING_NOTIFICATION'
          ? null
          : new Date(
              Date.parse(serverTime) + remainingSeconds * 1000,
            ).toISOString(),
      decidedAt: ['ACCEPTED', 'REJECTED', 'AUTO_REJECTED'].includes(status)
        ? serverTime
        : null,
    },
  }
}
