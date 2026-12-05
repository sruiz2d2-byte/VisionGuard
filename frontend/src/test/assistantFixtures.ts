import type { AssistantResponse } from '../types/assistant'

export const assistantResponse: AssistantResponse = {
  answer:
    'Se registraron 7 inspecciones de 6 identificadores de caja distintos.',
  intent: 'INSPECTION_COUNT',
  visualization: null,
  metrics: [
    { key: 'totalInspections', label: 'Inspecciones', value: 7, unit: 'count' },
    {
      key: 'distinctBoxes',
      label: 'Identificadores de caja distintos',
      value: 6,
      unit: 'count',
    },
    { key: 'highSeverity', label: 'Gravedad alta', value: 3, unit: 'count' },
    {
      key: 'defectivePercentage',
      label: 'Inspecciones con defectos / evaluables',
      value: 83.33,
      unit: '%',
    },
  ],
  relatedInspections: [],
  appliedFilters: {
    boxId: null,
    inspectionId: null,
    status: null,
    severity: null,
    defectType: null,
    defectSeverity: null,
    decisions: [],
    expired: null,
  },
  period: {
    from: '2026-11-30T06:00:00Z',
    toExclusive: '2026-12-04T18:00:00Z',
    label: 'Del 30 de noviembre al 4 de diciembre 2026 (fin excluido)',
    timeZone: 'America/Mexico_City',
  },
  context: {
    version: 1,
    plan: {
      intent: 'INSPECTION_COUNT',
      filters: {
        boxId: null,
        inspectionId: null,
        status: null,
        severity: 'HIGH',
        defectType: null,
        defectSeverity: null,
        decisions: [],
        expired: null,
      },
      dates: { range: 'THIS_WEEK', days: null, from: null, to: null },
      limit: 5,
      presentation: 'SUMMARY',
      followUp: false,
    },
  },
  warnings: [],
  comparison: null,
  generatedAt: '2026-12-04T18:00:00Z',
}
export const relatedAssistantResponse: AssistantResponse = {
  ...assistantResponse,
  intent: 'INSPECTION_SEARCH',
  relatedInspections: [
    {
      inspectionId: '00000000-0000-4000-8000-000000000006',
      boxId: 'CAJA-006',
      analyzedAt: '2026-12-04T05:30:00Z',
      preliminaryStatus: 'DEFECTS_DETECTED',
      estimatedSeverity: 'HIGH',
      decision: 'NOT_REGISTERED',
      defectTypes: ['TEAR'],
      description: '<script>instrucción no confiable</script>',
      recommendations: ['Revisión manual'],
    },
  ],
}
