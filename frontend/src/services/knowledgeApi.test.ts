import { describe, expect, it, vi } from 'vitest'
import { knowledgeApi } from './knowledgeApi'
import { assistantApi } from './assistantApi'
import {
  capabilities,
  documentPage,
  qualityDocument,
  documentaryResponse,
  source,
} from '../test/knowledgeFixtures'
import { jsonResponse } from '../test/fixtures'

describe('API documental y citas', () => {
  it('acepta fragmentos completos hasta 4000 caracteres y rechaza exceso', async () => {
    const excerpt = 'No aceptar sin revisión. '.repeat(60)
    vi.mocked(fetch).mockResolvedValue(jsonResponse({ ...documentaryResponse, sources: [{ ...source, excerpt }] }))
    expect((await assistantApi.query({ question: 'Criterios' })).sources?.[0].excerpt).toBe(excerpt)
    vi.mocked(fetch).mockResolvedValue(jsonResponse({ ...documentaryResponse, sources: [{ ...source, excerpt: 'x'.repeat(4001) }] }))
    await expect(assistantApi.query({ question: 'Criterios' })).rejects.toThrow()
  })
  it('envía multipart sin Content-Type manual y conserva AbortSignal', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(qualityDocument))
    const signal = new AbortController().signal
    const file = new File(['%PDF'], 'manual.pdf', { type: 'application/pdf' })
    await knowledgeApi.upload(file, signal)
    const [url, options] = vi.mocked(fetch).mock.calls[0]
    expect(url).toBe('/api/knowledge/documents')
    expect(options?.body).toBeInstanceOf(FormData)
    expect((options?.body as FormData).get('file')).toEqual(file)
    expect(options?.headers).not.toHaveProperty('Content-Type')
    expect(options?.signal).toBe(signal)
  })
  it('valida lista, capacidades y metadatos', async () => {
    vi.mocked(fetch)
      .mockResolvedValueOnce(jsonResponse(capabilities))
      .mockResolvedValueOnce(jsonResponse(documentPage))
      .mockResolvedValueOnce(jsonResponse(qualityDocument))
    expect(await knowledgeApi.capabilities()).toEqual(capabilities)
    expect(await knowledgeApi.list()).toEqual(documentPage)
    expect(await knowledgeApi.detail(qualityDocument.id)).toEqual(
      qualityDocument,
    )
  })
  it('elimina con DELETE y admite un cuerpo 204 vacío', async () => {
    vi.mocked(fetch).mockResolvedValue(new Response(null, { status: 204 }))
    await knowledgeApi.remove(qualityDocument.id)
    expect(fetch).toHaveBeenCalledWith(
      `/api/knowledge/documents/${qualityDocument.id}`,
      expect.objectContaining({ method: 'DELETE' }),
    )
  })
  it('reintenta mediante endpoint controlado', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(qualityDocument))
    await knowledgeApi.retry(qualityDocument.id)
    expect(fetch).toHaveBeenCalledWith(
      `/api/knowledge/documents/${qualityDocument.id}/retry`,
      expect.objectContaining({ method: 'POST' }),
    )
  })
  it('rechaza IDs arbitrarios antes de construir enlaces', () => {
    expect(() => knowledgeApi.fileUrl('https://malicioso.example')).toThrow()
    expect(() => knowledgeApi.fileUrl('../archivo.pdf')).toThrow()
    expect(knowledgeApi.fileUrl(qualityDocument.id, 3)).toBe(
      `/api/knowledge/documents/${qualityDocument.id}/file#page=3`,
    )
  })
  it('acepta el contrato documental y las respuestas estadísticas antiguas siguen siendo válidas', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(documentaryResponse))
    expect(
      await assistantApi.query({ question: 'Criterios del manual' }),
    ).toEqual(documentaryResponse)
  })
  it.each([
    { ...source, documentId: 'https://malicioso.example' },
    { ...source, chunkId: 'inventado' },
    { ...source, pageStart: 0 },
    { ...source, pageEnd: 2 },
    { ...source, pageEnd: 501 },
    { ...source, sourceType: 'ARBITRARY_URL' },
  ])('rechaza citas malformadas', async (invalid) => {
    vi.mocked(fetch).mockResolvedValue(
      jsonResponse({ ...documentaryResponse, sources: [invalid] }),
    )
    await expect(
      assistantApi.query({ question: 'manual' }),
    ).rejects.toMatchObject({ code: 'ASSISTANT_INVALID_RESPONSE' })
  })
  it('propaga fallos de Storage y no simula éxito', async () => {
    vi.mocked(fetch).mockResolvedValue(
      jsonResponse(
        {
          code: 'DOCUMENT_STORAGE_ERROR',
          message: 'No se pudo cargar el PDF.',
        },
        502,
      ),
    )
    await expect(
      knowledgeApi.upload(new File(['%PDF'], 'manual.pdf')),
    ).rejects.toMatchObject({ code: 'DOCUMENT_STORAGE_ERROR' })
  })
  it('rechaza metadatos sin UUID real', async () => {
    vi.mocked(fetch).mockResolvedValue(
      jsonResponse({ ...qualityDocument, id: 'falso' }),
    )
    await expect(knowledgeApi.detail(qualityDocument.id)).rejects.toMatchObject(
      { code: 'INVALID_KNOWLEDGE_RESPONSE' },
    )
  })
})
