import type { ProductType } from '../types/inspection'
import { readPdfResponse, requestResponse } from './api'

export type ReportPeriod = 'ALL' | 'LAST_30_DAYS' | 'CUSTOM'
export interface ConsolidatedReportRequest {
  productType?: ProductType
  period: ReportPeriod
  from?: string
  to?: string
  includeCharts: boolean
  includeDetails: boolean
}

export async function consolidatedReport(request: ConsolidatedReportRequest) {
  const response = await requestResponse('/reports/consolidated', {
    method: 'POST',
    headers: {
      Accept: 'application/pdf, application/json',
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(request),
  })
  const date = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'America/Mexico_City',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(new Date())
  return readPdfResponse(
    response,
    `VisionGuard_Reporte_${request.productType ?? 'TODOS'}_${date}.pdf`,
  )
}
