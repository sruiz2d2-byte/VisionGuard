import { describe, expect, it, vi } from 'vitest'
import { ApiError, inspectionsApi } from './api'
import { inspection, jsonResponse, page, stats } from '../test/fixtures'

describe('contratos HTTP', () => {
  it('envía paginación y filtros sin perder coincidencias exactas ni caracteres especiales', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(page))
    await inspectionsApi.list({
      page: 2,
      size: 10,
      boxId: 'CAJA & 1',
      preliminaryStatus: 'DEFECTS_DETECTED',
      estimatedSeverity: 'HIGH',
      from: '2026-12-01T00:00:00Z',
      to: '2026-12-03T23:59:59Z',
    })
    const url = new URL(
      String(vi.mocked(fetch).mock.calls[0][0]),
      'http://localhost',
    )
    expect(url.pathname).toBe('/api/inspections')
    expect(Object.fromEntries(url.searchParams)).toEqual({
      page: '2',
      size: '10',
      boxId: 'CAJA & 1',
      preliminaryStatus: 'DEFECTS_DETECTED',
      estimatedSeverity: 'HIGH',
      from: '2026-12-01T00:00:00Z',
      to: '2026-12-03T23:59:59Z',
    })
  })
  it('consulta estadísticas y detalle; las fotografías siempre se solicitan al backend', async () => {
    vi.mocked(fetch)
      .mockResolvedValueOnce(jsonResponse(stats))
      .mockResolvedValueOnce(jsonResponse(inspection))
    expect(await inspectionsApi.stats()).toEqual(stats)
    expect(await inspectionsApi.detail(inspection.inspectionId)).toEqual(
      inspection,
    )
    expect(vi.mocked(fetch).mock.calls[0][0]).toBe('/api/inspections/stats')
    expect(vi.mocked(fetch).mock.calls[1][0]).toBe(
      `/api/inspections/${inspection.inspectionId}`,
    )
    expect(inspectionsApi.imageUrl(inspection.inspectionId)).toBe(
      `/api/inspections/${inspection.inspectionId}/image`,
    )
  })
  it('envía multipart boxId e image sin forzar un boundary', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(inspection))
    const image = new File(['photo'], 'caja.png', { type: 'image/png' })
    await inspectionsApi.analyze('  CAJA-1  ', image)
    const [url, options] = vi.mocked(fetch).mock.calls[0]
    expect(url).toBe('/api/inspections/analyze')
    expect(options?.method).toBe('POST')
    expect(options?.body).toBeInstanceOf(FormData)
    const form = options?.body as FormData
    expect(form.get('boxId')).toBe('CAJA-1')
    expect((form.get('image') as File).name).toBe('caja.png')
    expect(options?.headers).not.toHaveProperty('Content-Type')
  })
  it('conserva el mensaje, código y espera del backend sin reintentar automáticamente', async () => {
    vi.mocked(fetch).mockResolvedValue(
      new Response(
        JSON.stringify({ code: 'AI_BUSY', message: 'Servicio ocupado.' }),
        { status: 429, headers: { 'Retry-After': '30' } },
      ),
    )
    await expect(inspectionsApi.stats()).rejects.toMatchObject({
      status: 429,
      code: 'AI_BUSY',
      message: 'Servicio ocupado.',
      retryAfter: '30',
    })
    expect(fetch).toHaveBeenCalledTimes(1)
  })
  it('maneja errores HTTP sin cuerpo JSON', async () => {
    vi.mocked(fetch).mockResolvedValue(
      new Response('Unavailable', { status: 503 }),
    )
    await expect(inspectionsApi.list()).rejects.toMatchObject({
      status: 503,
      code: 'HTTP_ERROR',
    })
  })
  it('explica fallos de conexión', async () => {
    vi.mocked(fetch).mockRejectedValue(new TypeError('Network failure'))
    await expect(inspectionsApi.stats()).rejects.toBeInstanceOf(ApiError)
  })
  it('preserva la cancelación de consultas', async () => {
    const cause = new DOMException('Aborted', 'AbortError')
    vi.mocked(fetch).mockRejectedValue(cause)
    await expect(
      inspectionsApi.list({}, new AbortController().signal),
    ).rejects.toBe(cause)
  })
})
