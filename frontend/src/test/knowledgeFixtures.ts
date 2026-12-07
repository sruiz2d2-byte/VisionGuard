import type {
  DocumentPage,
  KnowledgeCapabilities,
  QualityDocument,
} from '../types/knowledge'
import type { AssistantResponse, DocumentSource } from '../types/assistant'
import { assistantResponse } from './assistantFixtures'
export const capabilities: KnowledgeCapabilities = {
  enabled: true,
  maxDocumentSize: 5 * 1024 * 1024,
  maxDocumentPages: 150,
}
export const qualityDocument: QualityDocument = {
  id: '00000000-0000-4000-8000-000000000010',
  originalName: 'Manual de prueba.pdf',
  mimeType: 'application/pdf',
  sizeBytes: 2048,
  pageCount: 8,
  status: 'READY',
  embeddingModel: 'openai/text-embedding-3-small',
  embeddingDimensions: 1536,
  uploadedAt: '2026-12-05T15:00:00Z',
  updatedAt: '2026-12-05T15:01:00Z',
  errorCode: null,
  originalAvailable: true,
  indexCompatible: true,
}
export const documentPage: DocumentPage = {
  content: [qualityDocument],
  page: 0,
  size: 20,
  totalElements: 1,
}
export const source: DocumentSource = {
  documentId: qualityDocument.id,
  documentName: qualityDocument.originalName,
  chunkId: '00000000-0000-4000-8000-000000000011',
  pageStart: 3,
  pageEnd: 3,
  excerpt: 'Revisar el cierre y registrar cualquier rotura visible.',
  sourceType: 'QUALITY_MANUAL',
}
export const documentaryResponse: AssistantResponse = {
  ...assistantResponse,
  intent: 'DOCUMENT_QUERY',
  sourceKind: 'DOCUMENTS',
  sources: [source],
  answer: `Según los manuales cargados:\n[1] «${source.excerpt}»`,
  metrics: [],
  relatedInspections: [],
  period: null,
}
