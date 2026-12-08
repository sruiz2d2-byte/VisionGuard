import { describe, expect, it, vi } from 'vitest'
import { inspectionsApi } from './api'
import { knowledgeApi } from './knowledgeApi'
import { inspection, jsonResponse, page, stats } from '../test/fixtures'
import { qualityDocument } from '../test/knowledgeFixtures'
import type { ProductType } from '../types/inspection'

const usb = {
  ...inspection,
  productType: 'USB_CABLE' as const,
  defects: [
    {
      type: 'CONNECTOR_DAMAGE' as const,
      estimatedSeverity: 'HIGH' as const,
      approximateLocation: 'Conector',
      description: 'Deformación visible',
    },
  ],
}
describe('contratos multiproducto', () => {
  it('envía producto con la foto y conserva la identidad asignada por el backend', async () => {
    vi.mocked(fetch).mockResolvedValue(jsonResponse(usb))
    const photo = new File(['test'], 'usb.jpg', { type: 'image/jpeg' })
    expect(
      (await inspectionsApi.analyze(' USB-1 ', photo, 'USB_CABLE')).productType,
    ).toBe('USB_CABLE')
    const body = vi.mocked(fetch).mock.calls[0][1]?.body as FormData
    expect(body.get('productType')).toBe('USB_CABLE')
    expect(body.get('boxId')).toBe('USB-1')
  })
  it.each(['GENERAL', 'usb_cable', 'CAMERA'])(
    'rechaza el producto desconocido %s antes de llamar al backend',
    async (value) => {
      await expect(
        inspectionsApi.analyze(
          'ID',
          new File(['x'], 'usb.png'),
          value as ProductType,
        ),
      ).rejects.toMatchObject({ code: 'INVALID_PRODUCT_TYPE' })
      expect(fetch).not.toHaveBeenCalled()
    },
  )
  it('rechaza categorías cruzadas, desconocidas y cambios arbitrarios del tipo recibido', async () => {
    for (const result of [
      inspection,
      { ...usb, defects: inspection.defects },
      { ...usb, productType: 'OTHER' },
    ]) {
      vi.mocked(fetch).mockResolvedValue(jsonResponse(result))
      await expect(
        inspectionsApi.analyze(
          'USB-1',
          new File(['x'], 'usb.png'),
          'USB_CABLE',
        ),
      ).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
    }
  })
  it('pasa el mismo filtro al historial y estadísticas; detalle usa el tipo almacenado', async () => {
    vi.mocked(fetch)
      .mockResolvedValueOnce(jsonResponse(page))
      .mockResolvedValueOnce(jsonResponse(stats))
      .mockResolvedValueOnce(jsonResponse(usb))
    await inspectionsApi.list({ productType: 'USB_CABLE' })
    await inspectionsApi.stats({ productType: 'USB_CABLE' })
    expect(vi.mocked(fetch).mock.calls[0][0]).toBe(
      '/api/inspections?productType=USB_CABLE',
    )
    expect(vi.mocked(fetch).mock.calls[1][0]).toBe(
      '/api/inspections/stats?productType=USB_CABLE',
    )
    expect((await inspectionsApi.detail(usb.inspectionId)).productType).toBe(
      'USB_CABLE',
    )
  })
  it('envía clasificación USB del PDF y cambia metadatos con PATCH', async () => {
    vi.mocked(fetch).mockResolvedValue(
      jsonResponse({ ...qualityDocument, productType: 'USB_CABLE' }),
    )
    await knowledgeApi.upload(
      new File(['pdf'], 'manual.pdf'),
      undefined,
      'USB_CABLE',
    )
    expect(
      (vi.mocked(fetch).mock.calls[0][1]?.body as FormData).get('productType'),
    ).toBe('USB_CABLE')
    vi.mocked(fetch).mockResolvedValue(
      jsonResponse({ ...qualityDocument, productType: 'GENERAL' }),
    )
    await knowledgeApi.classify(qualityDocument.id, 'GENERAL')
    expect(vi.mocked(fetch).mock.calls[1][1]?.method).toBe('PATCH')
    expect(JSON.parse(String(vi.mocked(fetch).mock.calls[1][1]?.body))).toEqual(
      { productType: 'GENERAL' },
    )
  })
})
