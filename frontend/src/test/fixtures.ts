import type {
  InspectionDetail,
  InspectionPage,
  InspectionStats,
} from '../types/inspection'

// Datos exclusivos de pruebas; la aplicación no importa este módulo.
export const inspection: InspectionDetail = {
  inspectionId: '00000000-0000-4000-8000-000000000001',
  boxId: 'CAJA-PRUEBA',
  productType: 'BOX',
  analyzedAt: '2026-12-03T14:15:00Z',
  preliminaryStatus: 'DEFECTS_DETECTED',
  estimatedSeverity: 'HIGH',
  defects: [
    {
      type: 'TEAR',
      estimatedSeverity: 'HIGH',
      approximateLocation: 'Esquina superior derecha',
      description: 'Rotura visible en la unión.',
    },
  ],
  description: 'La caja presenta una rotura.',
  recommendations: ['Revisar el contenido y sustituir la caja.'],
  imagePath: 'private/test.jpg',
  aiModel: 'modelo-de-prueba',
}
export const page: InspectionPage = {
  content: [
    {
      ...inspection,
      decisionAvailability: 'NOT_REGISTERED',
      decisionStatus: null,
    },
  ],
  page: 0,
  size: 10,
  totalElements: 1,
  totalPages: 1,
  first: true,
  last: true,
}
export const stats: InspectionStats = {
  totalInspections: 12,
  noVisibleDefects: 7,
  defectsDetected: 3,
  notEvaluable: 2,
  totalDefects: 4,
  defectivePercentage: 30,
  defectsByType: {
    DENT: 1,
    TEAR: 3,
    DEFORMATION: 0,
    OPEN_PACKAGING: 0,
    LABEL_ISSUE: 0,
  },
  inspectionsBySeverity: { NONE: 7, LOW: 0, MEDIUM: 1, HIGH: 2, UNKNOWN: 2 },
  dailyEvolution: [{ date: '2026-12-03', totalInspections: 12 }],
}
export const jsonResponse = (data: unknown, status = 200) =>
  new Response(JSON.stringify(data), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
