import { ApiError, request, requestResponse } from './api'
import type {
  DocumentProduct,
  DocumentPage,
  KnowledgeCapabilities,
  QualityDocument,
} from '../types/knowledge'
import type { DocumentSource } from '../types/assistant'

export const isUuid = (v: unknown): v is string =>
  typeof v === 'string' &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(v)
const object = (v: unknown): v is Record<string, unknown> =>
  v !== null && typeof v === 'object' && !Array.isArray(v)
const date = (v: unknown) =>
  typeof v === 'string' && Number.isFinite(Date.parse(v))
const positive = (v: unknown): v is number =>
  typeof v === 'number' && Number.isSafeInteger(v) && v > 0
export function isDocumentSource(v: unknown): v is DocumentSource {
  return (
    object(v) &&
    isUuid(v.documentId) &&
    isUuid(v.chunkId) &&
    typeof v.documentName === 'string' &&
    v.documentName.length <= 255 &&
    positive(v.pageStart) &&
    positive(v.pageEnd) &&
    v.pageStart <= v.pageEnd &&
    v.pageEnd <= 500 &&
    typeof v.excerpt === 'string' &&
    v.excerpt.length > 0 &&
    v.excerpt.length <= 4000 &&
    v.sourceType === 'QUALITY_MANUAL'
  )
}
function document(value: unknown): QualityDocument {
  if (
    !object(value) ||
    !isUuid(value.id) ||
    typeof value.originalName !== 'string' ||
    value.originalName.length > 255 ||
    value.mimeType !== 'application/pdf' ||
    (value.productType !== undefined &&
      value.productType !== null &&
      !['BOX', 'USB_CABLE', 'GENERAL'].includes(String(value.productType))) ||
    !positive(value.sizeBytes) ||
    !positive(value.pageCount) ||
    !['PROCESSING', 'READY', 'FAILED', 'DELETING'].includes(
      String(value.status),
    ) ||
    !date(value.uploadedAt) ||
    !date(value.updatedAt) ||
    typeof value.embeddingModel !== 'string' ||
    !positive(value.embeddingDimensions) ||
    value.embeddingDimensions > 4096 ||
    (value.errorCode !== null && typeof value.errorCode !== 'string') ||
    typeof value.originalAvailable !== 'boolean' ||
    typeof value.indexCompatible !== 'boolean'
  )
    throw invalid()
  return value as unknown as QualityDocument
}
function invalid() {
  return new ApiError(
    'El servidor devolvió información documental inválida.',
    502,
    'INVALID_KNOWLEDGE_RESPONSE',
  )
}
function endpoint(id: string) {
  if (!isUuid(id)) throw invalid()
  return `/knowledge/documents/${id}`
}
export const knowledgeApi = {
  capabilities: async (
    signal?: AbortSignal,
  ): Promise<KnowledgeCapabilities> => {
    const v = await request<unknown>('/knowledge/capabilities', { signal })
    if (
      !object(v) ||
      typeof v.enabled !== 'boolean' ||
      !positive(v.maxDocumentSize) ||
      !positive(v.maxDocumentPages)
    )
      throw invalid()
    return v as unknown as KnowledgeCapabilities
  },
  list: async (page = 0, signal?: AbortSignal): Promise<DocumentPage> => {
    const v = await request<unknown>(
      `/knowledge/documents?page=${page}&size=20`,
      { signal },
    )
    if (
      !object(v) ||
      !Array.isArray(v.content) ||
      v.content.length > 50 ||
      !Number.isInteger(v.page) ||
      !positive(v.size) ||
      typeof v.totalElements !== 'number' ||
      !Number.isSafeInteger(v.totalElements) ||
      v.totalElements < 0
    )
      throw invalid()
    return {
      content: v.content.map(document),
      page: v.page as number,
      size: v.size,
      totalElements: v.totalElements,
    }
  },
  detail: async (id: string, signal?: AbortSignal) =>
    document(await request<unknown>(endpoint(id), { signal })),
  upload: async (
    file: File,
    signal?: AbortSignal,
    productType: DocumentProduct = 'BOX',
  ) => {
    const body = new FormData()
    body.append('file', file)
    if (!['BOX', 'USB_CABLE', 'GENERAL'].includes(productType)) throw invalid()
    body.append('productType', productType)
    return document(
      await request<unknown>('/knowledge/documents', {
        method: 'POST',
        body,
        signal,
      }),
    )
  },
  classify: async (
    id: string,
    productType: DocumentProduct,
    signal?: AbortSignal,
  ) => {
    if (!['BOX', 'USB_CABLE', 'GENERAL'].includes(productType)) throw invalid()
    return document(
      await request<unknown>(`${endpoint(id)}/classification`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ productType }),
        signal,
      }),
    )
  },
  retry: async (id: string, signal?: AbortSignal) =>
    document(
      await request<unknown>(`${endpoint(id)}/retry`, {
        method: 'POST',
        signal,
      }),
    ),
  remove: async (id: string, signal?: AbortSignal) => {
    await requestResponse(endpoint(id), { method: 'DELETE', signal })
  },
  fileUrl: (id: string, page?: number) =>
    `/api${endpoint(id)}/file${page && Number.isInteger(page) && page > 0 && page <= 500 ? `#page=${page}` : ''}`,
}
