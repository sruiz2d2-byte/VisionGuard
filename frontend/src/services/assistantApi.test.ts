import { describe, expect, it, vi } from 'vitest'
import { assistantApi } from './assistantApi'
import {
  assistantResponse,
  relatedAssistantResponse,
} from '../test/assistantFixtures'
import { jsonResponse } from '../test/fixtures'

describe('contrato HTTP del asistente', () => {
  it('envía JSON y AbortSignal y valida la respuesta estructurada', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(relatedAssistantResponse))
    const signal = new AbortController().signal
    expect(
      await assistantApi.query({ question: 'Busca CAJA-006' }, signal),
    ).toEqual(relatedAssistantResponse)
    expect(fetch).toHaveBeenCalledWith(
      '/api/assistant/query',
      expect.objectContaining({
        method: 'POST',
        signal,
        body: JSON.stringify({ question: 'Busca CAJA-006' }),
      }),
    )
  })
  it('el resumen usa GET sin pedir interpretación al proveedor', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(assistantResponse))
    await assistantApi.overview()
    expect(fetch).toHaveBeenCalledWith(
      '/api/assistant/overview',
      expect.objectContaining({ headers: { Accept: 'application/json' } }),
    )
  })
  it.each([
    null,
    {},
    { ...assistantResponse, answer: ' ' },
    { ...assistantResponse, metrics: [{ value: '7' }] },
    {
      ...assistantResponse,
      relatedInspections: [
        {
          ...relatedAssistantResponse.relatedInspections[0],
          inspectionId: 'https://malicioso.example',
        },
      ],
    },
    {
      ...assistantResponse,
      visualization: {
        type: 'bar',
        title: 'falsa',
        points: [{ key: 'x', label: 'x', value: -1 }],
      },
    },
    {
      ...assistantResponse,
      visualization: {
        type: 'bar',
        title: 'excesiva',
        points: Array.from({ length: 367 }, (_, i) => ({
          key: `${i}`,
          label: `${i}`,
          value: i,
        })),
      },
    },
  ])('rechaza respuestas vacías o inválidas', async (payload) => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(payload))
    await expect(
      assistantApi.query({ question: 'test' }),
    ).rejects.toMatchObject({ code: 'ASSISTANT_INVALID_RESPONSE' })
  })
  it('propaga el error controlado del backend y no lo convierte en éxito', async () => {
    vi.mocked(fetch).mockResolvedValue(
      jsonResponse(
        { code: 'ASSISTANT_PROVIDER_ERROR', message: 'Modelo no disponible' },
        503,
      ),
    )
    await expect(
      assistantApi.query({ question: 'test' }),
    ).rejects.toMatchObject({ status: 503, message: 'Modelo no disponible' })
  })
  it('rechaza cuerpos que no sean JSON', async () => {
    vi.mocked(fetch).mockResolvedValue(new Response('', { status: 200 }))
    await expect(assistantApi.overview()).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
  })
})
