export type DocumentProduct = 'BOX' | 'USB_CABLE' | 'GENERAL'
export type DocumentStatus = 'PROCESSING' | 'READY' | 'FAILED' | 'DELETING'
export interface QualityDocument {
  productType?: DocumentProduct | null
  id: string
  originalName: string
  mimeType: 'application/pdf'
  sizeBytes: number
  pageCount: number
  status: DocumentStatus
  embeddingModel: string
  embeddingDimensions: number
  uploadedAt: string
  updatedAt: string
  errorCode: string | null
  originalAvailable: boolean
  indexCompatible: boolean
}
export interface KnowledgeCapabilities {
  enabled: boolean
  maxDocumentSize: number
  maxDocumentPages: number
}
export interface DocumentPage {
  content: QualityDocument[]
  page: number
  size: number
  totalElements: number
}
