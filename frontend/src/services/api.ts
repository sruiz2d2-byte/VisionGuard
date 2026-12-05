import type {
  InspectionDetail,
  InspectionNotification,
  InspectionFilters,
  InspectionPage,
  InspectionResponse,
  InspectionStats,
} from '../types/inspection'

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

async function requestResponse(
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
    } | null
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

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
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

function query(params: object) {
  const search = new URLSearchParams()
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '')
      search.set(key, String(value))
  })
  return search.size ? `?${search}` : ''
}

export const inspectionsApi = {
  list: (
    filters: InspectionFilters & { page?: number; size?: number } = {},
    signal?: AbortSignal,
  ) => request<InspectionPage>(`/inspections${query(filters)}`, { signal }),
  stats: (
    filters: Pick<InspectionFilters, 'from' | 'to'> = {},
    signal?: AbortSignal,
  ) =>
    request<InspectionStats>(`/inspections/stats${query(filters)}`, { signal }),
  detail: (id: string, signal?: AbortSignal) =>
    request<InspectionDetail>(`/inspections/${encodeURIComponent(id)}`, {
      signal,
    }),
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
    if (
      response.headers
        .get('Content-Type')
        ?.split(';')[0]
        .trim()
        .toLowerCase() !== 'application/pdf'
    ) {
      throw new ApiError(
        'El servidor no devolvió un reporte PDF válido.',
        response.status,
        'INVALID_REPORT',
      )
    }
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
        : `VisionGuard_${id.replace(/[^A-Za-z0-9-]/g, '') || 'inspeccion'}.pdf`
    return { blob, filename }
  },
  analyze: (boxId: string, image: File) => {
    const form = new FormData()
    form.append('boxId', boxId.trim())
    form.append('image', image)
    // El navegador añade Content-Type y el boundary multipart.
    return request<InspectionResponse>('/inspections/analyze', {
      method: 'POST',
      body: form,
    })
  },
}
