import type {
  ProductType,
  InspectionDetail,
  InspectionNotification,
  InspectionFilters,
  InspectionPage,
  InspectionResponse,
  InspectionStats,
} from '../types/inspection'
import type { AlertSettings, DecisionLookup } from '../types/decision'
import { isDecisionLookup } from '../utils/decisions'
import { isProductType, productDefects } from '../utils/products'

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly retryAfter: string | null
  constructor(
    message: string,
    status: number,
    code: string,
    retryAfter: string | null = null,
  ) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.retryAfter = retryAfter
  }
}

export class DecisionConflictError extends ApiError {
  readonly current: DecisionLookup
  constructor(message: string, current: DecisionLookup) {
    super(message, 409, 'DECISION_CONFLICT')
    this.current = current
  }
}

export async function requestResponse(
  path: string,
  options: RequestInit = {},
): Promise<Response> {
  let response: Response
  try {
    response = await fetch(`/api${path}`, {
      ...options,
      headers: { Accept: 'application/json', ...options.headers },
    })
  } catch (error) {
    if (
      typeof error === 'object' &&
      error !== null &&
      'name' in error &&
      error.name === 'AbortError'
    )
      throw error
    throw new ApiError(
      'No se pudo conectar con el servidor. Comprueba que el backend esté iniciado.',
      0,
      'NETWORK_ERROR',
    )
  }
  if (!response.ok) {
    const body = (await response.json().catch(() => null)) as {
      message?: unknown
      code?: unknown
      current?: unknown
    } | null
    if (
      response.status === 409 &&
      body?.code === 'DECISION_CONFLICT' &&
      isDecisionLookup(body.current)
    )
      throw new DecisionConflictError(
        typeof body.message === 'string'
          ? body.message
          : 'La decisión ya no está disponible.',
        body.current,
      )
    throw new ApiError(
      typeof body?.message === 'string'
        ? body.message
        : `No se pudo completar la solicitud (HTTP ${response.status}).`,
      response.status,
      typeof body?.code === 'string' ? body.code : 'HTTP_ERROR',
      response.headers.get('Retry-After'),
    )
  }
  return response
}

export async function request<T>(
  path: string,
  options: RequestInit = {},
): Promise<T> {
  const response = await requestResponse(path, options)
  try {
    return (await response.json()) as T
  } catch {
    throw new ApiError(
      'El servidor devolvió una respuesta que no se pudo interpretar.',
      response.status,
      'INVALID_RESPONSE',
    )
  }
}

export async function readPdfResponse(
  response: Response,
  fallbackFilename: string,
) {
  if (
    response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() !==
    'application/pdf'
  )
    throw new ApiError(
      'El servidor no devolvió un reporte PDF válido.',
      response.status,
      'INVALID_REPORT',
    )
  const blob = await response.blob().catch(() => {
    throw new ApiError(
      'No se pudo recibir el reporte PDF completo. Inténtalo de nuevo.',
      response.status,
      'REPORT_DOWNLOAD_ERROR',
    )
  })
  if (!blob.size)
    throw new ApiError(
      'El reporte PDF recibido está vacío.',
      response.status,
      'EMPTY_REPORT',
    )
  const proposed = /filename="([^"]+)"/i.exec(
    response.headers.get('Content-Disposition') ?? '',
  )?.[1]
  const filename =
    proposed && /^[A-Za-z0-9][A-Za-z0-9_.-]{0,179}\.pdf$/.test(proposed)
      ? proposed
      : fallbackFilename
  return { blob, filename }
}

function query(params: object) {
  const search = new URLSearchParams()
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '')
      search.set(key, String(value))
  })
  return search.size ? `?${search}` : ''
}

function checkedInspection<
  T extends { productType?: ProductType; defects?: { type: string }[] },
>(value: T, expected?: ProductType): T & { productType: ProductType } {
  const productType =
    value.productType === undefined ? 'BOX' : value.productType
  if (
    !isProductType(productType) ||
    (expected && productType !== expected) ||
    value.defects?.some(
      (defect) =>
        !productDefects[productType].some((type) => type === defect.type),
    )
  )
    throw new ApiError(
      'El servidor devolvió un producto o defectos incompatibles.',
      502,
      'INVALID_RESPONSE',
    )
  return { ...value, productType }
}
function checkProductFilter(filters: InspectionFilters) {
  if (filters.productType && !isProductType(filters.productType))
    throw new ApiError('Producto no válido.', 400, 'INVALID_PRODUCT_TYPE')
}
export const inspectionsApi = {
  list: (
    filters: InspectionFilters & { page?: number; size?: number } = {},
    signal?: AbortSignal,
  ) => {
    checkProductFilter(filters)
    return request<InspectionPage>(`/inspections${query(filters)}`, {
      signal,
    }).then((page) => ({
      ...page,
      content: page.content.map((row) => checkedInspection(row)),
    }))
  },
  stats: (
    filters: Pick<InspectionFilters, 'from' | 'to' | 'productType'> = {},
    signal?: AbortSignal,
  ) => {
    checkProductFilter(filters)
    return request<InspectionStats>(`/inspections/stats${query(filters)}`, {
      signal,
    })
  },
  detail: (id: string, signal?: AbortSignal) =>
    request<InspectionDetail>(`/inspections/${encodeURIComponent(id)}`, {
      signal,
    }).then((row) => checkedInspection(row)),
  imageUrl: (id: string) => `/api/inspections/${encodeURIComponent(id)}/image`,
  notification: (id: string, signal?: AbortSignal) =>
    request<InspectionNotification>(
      `/inspections/${encodeURIComponent(id)}/notification`,
      { signal },
    ),
  report: async (id: string) => {
    const response = await requestResponse(
      `/inspections/${encodeURIComponent(id)}/report`,
      {
        headers: { Accept: 'application/pdf, application/json' },
      },
    )
    return readPdfResponse(
      response,
      `VisionGuard_${id.replace(/[^A-Za-z0-9-]/g, '') || 'inspeccion'}.pdf`,
    )
  },
  analyze: async (
    boxId: string,
    image: File,
    productType: ProductType = 'BOX',
  ) => {
    if (!isProductType(productType))
      throw new ApiError('Producto no válido.', 400, 'INVALID_PRODUCT_TYPE')
    const form = new FormData()
    form.append('boxId', boxId.trim())
    form.append('image', image)
    form.append('productType', productType)
    // El navegador añade Content-Type y el boundary multipart.
    const result = await request<InspectionResponse>('/inspections/analyze', {
      method: 'POST',
      body: form,
    })
    return checkedInspection(result, productType)
  },
}

export const alertSettingsApi = {
  get: (signal?: AbortSignal) =>
    request<AlertSettings>('/settings/alerts', { signal }),
  update: (settings: AlertSettings, signal?: AbortSignal) =>
    request<AlertSettings>('/settings/alerts', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(settings),
      signal,
    }),
}

export const decisionsApi = {
  get: (id: string, signal?: AbortSignal) =>
    request<DecisionLookup>(`/inspections/${encodeURIComponent(id)}/decision`, {
      signal,
    }),
  decide: (id: string, status: 'ACCEPTED' | 'REJECTED', signal?: AbortSignal) =>
    request<DecisionLookup>(`/inspections/${encodeURIComponent(id)}/decision`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ status }),
      signal,
    }),
}
