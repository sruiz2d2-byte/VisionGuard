import { describe, expect, it, vi } from 'vitest'
import {
  ApiError,
  DecisionConflictError,
  alertSettingsApi,
  decisionsApi,
} from './api'
import { decisionFixture } from '../test/decisionFixtures'
import { inspection, jsonResponse } from '../test/fixtures'

describe('contratos de configuración y decisiones', () => {
  it('consulta y guarda solo las dos propiedades públicas de configuración', async () => {
    const settings = {
      recipient: 'review@example.com',
      responseTimeoutSeconds: 300,
    }
    vi.mocked(fetch).mockImplementation(async () => jsonResponse(settings))
    expect(await alertSettingsApi.get()).toEqual(settings)
    expect(await alertSettingsApi.update(settings)).toEqual(settings)
    expect(vi.mocked(fetch).mock.calls[0][0]).toBe('/api/settings/alerts')
    const [url, request] = vi.mocked(fetch).mock.calls[1]
    expect(url).toBe('/api/settings/alerts')
    expect(request?.method).toBe('PUT')
    expect(JSON.parse(String(request?.body))).toEqual(settings)
  })

  it.each(['ACCEPTED', 'REJECTED'] as const)(
    'envía únicamente el estado %s y conserva el DTO completo',
    async (status) => {
      const current = decisionFixture(status)
      vi.mocked(fetch).mockImplementation(async () => jsonResponse(current))
      expect(await decisionsApi.get(inspection.inspectionId)).toEqual(current)
      expect(
        await decisionsApi.decide(inspection.inspectionId, status),
      ).toEqual(current)
      expect(vi.mocked(fetch).mock.calls[0][0]).toBe(
        `/api/inspections/${inspection.inspectionId}/decision`,
      )
      const request = vi.mocked(fetch).mock.calls[1][1]
      expect(request?.method).toBe('POST')
      expect(JSON.parse(String(request?.body))).toEqual({ status })
    },
  )

  it('preserva current en conflictos válidos y no confía en cuerpos mal formados', async () => {
    const current = decisionFixture('AUTO_REJECTED', 0)
    vi.mocked(fetch)
      .mockResolvedValueOnce(
        jsonResponse(
          { code: 'DECISION_CONFLICT', message: 'Plazo vencido', current },
          409,
        ),
      )
      .mockResolvedValueOnce(
        jsonResponse(
          { code: 'DECISION_CONFLICT', current: { status: 'ACCEPTED' } },
          409,
        ),
      )
    await expect(
      decisionsApi.decide(inspection.inspectionId, 'ACCEPTED'),
    ).rejects.toMatchObject({ current, status: 409 })
    try {
      await decisionsApi.decide(inspection.inspectionId, 'ACCEPTED')
    } catch (failure) {
      expect(failure).toBeInstanceOf(ApiError)
      expect(failure).not.toBeInstanceOf(DecisionConflictError)
    }
  })
})
