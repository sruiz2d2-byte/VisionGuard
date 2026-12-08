import { ApiError, request } from './api'
import type { AssistantRequest, AssistantResponse } from '../types/assistant'
import { defectLabels, severityLabels, statusLabels } from '../utils/labels'
import { decisionLabels } from '../utils/decisions'
import { isProductType } from '../utils/products'
import { isDocumentSource } from './knowledgeApi'

const intents = [
  'INSPECTION_COUNT',
  'INSPECTION_SEARCH',
  'INSPECTION_DETAIL',
  'INSPECTION_STATUS_BREAKDOWN',
  'SEVERITY_BREAKDOWN',
  'DEFECT_COUNT',
  'DEFECT_TYPE_BREAKDOWN',
  'DEFECT_SEARCH',
  'DECISION_COUNT',
  'DECISION_BREAKDOWN',
  'DECISION_SEARCH',
  'PERIOD_COMPARISON',
  'PRODUCT_COMPARISON',
  'QUALITY_OVERVIEW',
  'CLARIFICATION',
  'OUT_OF_SCOPE',
  'DOCUMENT_QUERY',
  'HYBRID_QUERY',
]
const isObject = (v: unknown): v is Record<string, unknown> =>
  !!v && typeof v === 'object'
const text = (v: unknown): v is string => typeof v === 'string'
const finite = (v: unknown): v is number =>
  typeof v === 'number' && Number.isFinite(v)
const date = (v: unknown) => text(v) && Number.isFinite(Date.parse(v))
const uuid = (v: unknown) =>
  text(v) &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(v)
const strings = (v: unknown, max: number) =>
  Array.isArray(v) && v.length <= max && v.every(text)
const period = (v: unknown) =>
  isObject(v) &&
  (v.from === null || date(v.from)) &&
  date(v.toExclusive) &&
  text(v.label) &&
  text(v.timeZone)

function checked(value: unknown): AssistantResponse {
  if (
    isObject(value) &&
    ((value.sources !== undefined &&
      (!Array.isArray(value.sources) ||
        value.sources.length > 10 ||
        !value.sources.every(isDocumentSource))) ||
      (value.sourceKind !== undefined &&
        !['INSPECTIONS', 'DOCUMENTS', 'HYBRID', 'NONE'].includes(
          String(value.sourceKind),
        )))
  )
    throw invalid()
  if (
    !isObject(value) ||
    !text(value.answer) ||
    !value.answer.trim() ||
    value.answer.length > 16000 ||
    !intents.includes(String(value.intent)) ||
    !date(value.generatedAt) ||
    !Array.isArray(value.metrics) ||
    value.metrics.length > 30 ||
    !value.metrics.every(
      (m) =>
        isObject(m) &&
        text(m.key) &&
        text(m.label) &&
        finite(m.value) &&
        text(m.unit),
    ) ||
    !strings(value.warnings, 30) ||
    (value.period !== null && !period(value.period)) ||
    !isObject(value.appliedFilters) ||
    (value.appliedFilters.productType != null &&
      !isProductType(value.appliedFilters.productType)) ||
    (value.context !== null &&
      (!isObject(value.context) ||
        value.context.version !== 1 ||
        !isObject(value.context.plan))) ||
    (value.comparison !== null &&
      (!isObject(value.comparison) ||
        !period(value.comparison.period) ||
        !isObject(value.comparison.metrics) ||
        !Object.values(value.comparison.metrics).every(finite) ||
        !isObject(value.comparison.defects) ||
        !Object.values(value.comparison.defects).every(finite) ||
        (value.comparison.defectChangePercentage !== null &&
          !finite(value.comparison.defectChangePercentage)))) ||
    !Array.isArray(value.relatedInspections) ||
    value.relatedInspections.length > 20 ||
    !value.relatedInspections.every(
      (r) =>
        isObject(r) &&
        uuid(r.inspectionId) &&
        text(r.boxId) &&
        (r.productType === undefined || isProductType(r.productType)) &&
        date(r.analyzedAt) &&
        text(r.preliminaryStatus) &&
        Object.hasOwn(statusLabels, r.preliminaryStatus) &&
        text(r.estimatedSeverity) &&
        Object.hasOwn(severityLabels, r.estimatedSeverity) &&
        text(r.decision) &&
        (Object.hasOwn(decisionLabels, r.decision) ||
          ['NOT_REQUIRED', 'NOT_REGISTERED'].includes(r.decision)) &&
        text(r.description) &&
        strings(r.recommendations, 3) &&
        Array.isArray(r.defectTypes) &&
        r.defectTypes.every((t) => text(t) && Object.hasOwn(defectLabels, t)),
    )
  )
    throw invalid()
  const chart = value.visualization
  if (
    chart !== null &&
    (!isObject(chart) ||
      !['bar', 'donut', 'line'].includes(String(chart.type)) ||
      !text(chart.title) ||
      !Array.isArray(chart.points) ||
      chart.points.length > 366 ||
      !chart.points.every(
        (p) =>
          isObject(p) &&
          text(p.key) &&
          text(p.label) &&
          finite(p.value) &&
          p.value >= 0,
      ))
  )
    throw invalid()
  return value as unknown as AssistantResponse
}
function invalid() {
  return new ApiError(
    'El servidor devolvió una respuesta vacía o inválida del asistente. Puedes reintentar.',
    502,
    'ASSISTANT_INVALID_RESPONSE',
  )
}
export const assistantApi = {
  query: async (body: AssistantRequest, signal?: AbortSignal) =>
    checked(
      await request<unknown>('/assistant/query', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
        signal,
      }),
    ),
  overview: async (signal?: AbortSignal) =>
    checked(await request<unknown>('/assistant/overview', { signal })),
}
