import {
  act,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { DocumentsPage } from './DocumentsPage'
import { knowledgeApi } from '../services/knowledgeApi'
import {
  capabilities,
  documentPage,
  qualityDocument,
} from '../test/knowledgeFixtures'
import type { QualityDocument } from '../types/knowledge'
import { AnalysisProvider } from '../components/AnalysisProvider'
import { AppLayout } from '../layouts/AppLayout'

function mount() {
  return render(
    <MemoryRouter>
      <DocumentsPage />
    </MemoryRouter>,
  )
}
function file(
  name = 'manual.pdf',
  type = 'application/pdf',
  content = '%PDF-1.7 test',
) {
  return new File([content], name, { type })
}
async function select() {
  await userEvent
    .setup()
    .upload(await screen.findByLabelText('Seleccionar PDF'), file())
}
beforeEach(() => {
  vi.spyOn(knowledgeApi, 'capabilities').mockResolvedValue(capabilities)
  vi.spyOn(knowledgeApi, 'list').mockResolvedValue(documentPage)
  vi.spyOn(knowledgeApi, 'upload').mockResolvedValue(qualityDocument)
  vi.spyOn(knowledgeApi, 'retry').mockResolvedValue(qualityDocument)
  vi.spyOn(knowledgeApi, 'remove').mockResolvedValue(undefined)
})
describe('gestión de manuales de calidad', () => {
  it('carga manuales USB con clasificación explícita y permite corregir la clasificación sin reindexar', async () => {
    const user = userEvent.setup()
    const classify = vi
      .spyOn(knowledgeApi, 'classify')
      .mockResolvedValue({ ...qualityDocument, productType: 'USB_CABLE' })
    mount()
    await user.selectOptions(
      await screen.findByLabelText('Producto del manual'),
      'USB_CABLE',
    )
    await select()
    await user.click(screen.getByRole('button', { name: 'Cargar e indexar' }))
    await waitFor(() =>
      expect(knowledgeApi.upload).toHaveBeenCalledWith(
        expect.any(File),
        expect.any(AbortSignal),
        'USB_CABLE',
      ),
    )
    await screen.findByText('Documento procesado y disponible para consulta.')
    await user.selectOptions(
      screen.getByLabelText(`Clasificación de ${qualityDocument.originalName}`),
      'USB_CABLE',
    )
    await waitFor(() =>
      expect(classify).toHaveBeenCalledWith(
        qualityDocument.id,
        'USB_CABLE',
        expect.any(AbortSignal),
      ),
    )
    expect(knowledgeApi.retry).not.toHaveBeenCalled()
  })
  it('muestra la sección en la navegación existente', async () => {
    render(
      <MemoryRouter initialEntries={['/documentos']}>
        <AnalysisProvider>
          <Routes>
            <Route element={<AppLayout />}>
              <Route path="documentos" element={<DocumentsPage />} />
            </Route>
          </Routes>
        </AnalysisProvider>
      </MemoryRouter>,
    )
    expect(screen.getByRole('link', { name: 'Documentos' })).toHaveAttribute(
      'href',
      '/documentos',
    )
    expect(
      await screen.findByRole('heading', { name: 'Manuales de calidad' }),
    ).toBeInTheDocument()
  })
  it('muestra estado vacío sin cifras ficticias y carga solo tras intervención explícita', async () => {
    vi.mocked(knowledgeApi.list).mockResolvedValue({
      ...documentPage,
      content: [],
      totalElements: 0,
    })
    mount()
    expect(
      await screen.findByText(/Todavía no hay manuales cargados/),
    ).toBeInTheDocument()
    await select()
    expect(knowledgeApi.upload).not.toHaveBeenCalled()
    await userEvent
      .setup()
      .click(screen.getByRole('button', { name: 'Cargar e indexar' }))
    expect(
      await screen.findByText(
        'Documento procesado y disponible para consulta.',
      ),
    ).toBeInTheDocument()
    expect(knowledgeApi.upload).toHaveBeenCalledWith(
      expect.any(File),
      expect.any(AbortSignal),
      'BOX',
    )
  })
  it.each([
    ['manual.txt', 'text/plain', 'texto'],
    ['manual.pdf', 'application/pdf', ''],
  ])('valida archivos antes de enviarlos: %s', async (name, type, content) => {
    mount()
    const input = await screen.findByLabelText('Seleccionar PDF')
    fireEvent.change(input, { target: { files: [file(name, type, content)] } })
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Cargar e indexar' }),
    ).toBeDisabled()
    expect(knowledgeApi.upload).not.toHaveBeenCalled()
  })
  it('rechaza PDF demasiado grande', async () => {
    mount()
    const input = await screen.findByLabelText('Seleccionar PDF')
    fireEvent.change(input, {
      target: {
        files: [
          file(
            'manual.pdf',
            'application/pdf',
            'x'.repeat(5 * 1024 * 1024 + 1),
          ),
        ],
      },
    })
    expect(await screen.findByRole('alert')).toHaveTextContent('tamaño máximo')
  })
  it('muestra estados PROCESSING READY FAILED y recuperación de eliminación', async () => {
    const docs: QualityDocument[] = [
      'READY',
      'PROCESSING',
      'FAILED',
      'DELETING',
    ].map((status, i) => ({
      ...qualityDocument,
      id: `00000000-0000-4000-8000-00000000001${i}`,
      originalName: `Manual ${i}.pdf`,
      status: status as QualityDocument['status'],
    }))
    vi.mocked(knowledgeApi.list).mockResolvedValue({
      ...documentPage,
      content: docs,
      totalElements: 4,
    })
    mount()
    expect(await screen.findByText('Disponible')).toBeInTheDocument()
    expect(screen.getByText('Procesando')).toBeInTheDocument()
    expect(screen.getByText('Error de indexación')).toBeInTheDocument()
    expect(screen.getByText('Eliminación pendiente')).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Recuperar procesamiento' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Reintentar eliminación' }),
    ).toBeInTheDocument()
  })
  it('abre el original mediante endpoint privado y reintenta fallos', async () => {
    vi.mocked(knowledgeApi.list).mockResolvedValue({
      ...documentPage,
      content: [
        {
          ...qualityDocument,
          status: 'FAILED',
          errorCode: 'RAG_PROVIDER_TIMEOUT',
        },
      ],
    })
    mount()
    expect(
      await screen.findByRole('link', { name: 'Ver PDF' }),
    ).toHaveAttribute(
      'href',
      `/api/knowledge/documents/${qualityDocument.id}/file`,
    )
    await userEvent
      .setup()
      .click(screen.getByRole('button', { name: 'Reintentar' }))
    await waitFor(() =>
      expect(knowledgeApi.retry).toHaveBeenCalledWith(
        qualityDocument.id,
        expect.any(AbortSignal),
      ),
    )
    expect(
      await screen.findByText('Indexación completada.'),
    ).toBeInTheDocument()
  })
  it('solicita confirmación y permite cancelar antes de eliminar', async () => {
    const user = userEvent.setup()
    mount()
    await user.click(await screen.findByRole('button', { name: 'Eliminar' }))
    const dialog = screen.getByRole('alertdialog')
    expect(dialog).toHaveTextContent('Manual de prueba.pdf')
    expect(knowledgeApi.remove).not.toHaveBeenCalled()
    await user.click(within(dialog).getByRole('button', { name: 'Cancelar' }))
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Eliminar' }))
    await user.click(
      screen.getByRole('button', { name: 'Confirmar eliminación' }),
    )
    expect(await screen.findByText('Documento eliminado.')).toBeInTheDocument()
    expect(knowledgeApi.remove).toHaveBeenCalledWith(
      qualityDocument.id,
      expect.any(AbortSignal),
    )
  })
  it('bloquea envíos duplicados, informa procesamiento y aborta al desmontar', async () => {
    let resolve!: (value: QualityDocument) => void
    vi.mocked(knowledgeApi.upload).mockReturnValue(
      new Promise((done) => {
        resolve = done
      }),
    )
    const view = mount()
    await select()
    fireEvent.submit(
      screen.getByRole('button', { name: 'Cargar e indexar' }).closest('form')!,
    )
    expect(
      screen.getByText(/Procesando la operación documental/),
    ).toBeInTheDocument()
    fireEvent.submit(
      screen.getByRole('button', { name: 'Cargar e indexar' }).closest('form')!,
    )
    expect(knowledgeApi.upload).toHaveBeenCalledTimes(1)
    const signal = vi.mocked(knowledgeApi.upload).mock.calls[0][1]!
    view.unmount()
    expect(signal.aborted).toBe(true)
    await act(async () => resolve(qualityDocument))
  })
  it('muestra errores de carga y orienta a revisar el estado antes de reintentar', async () => {
    vi.mocked(knowledgeApi.upload).mockRejectedValue(
      new Error('Storage no disponible'),
    )
    mount()
    await select()
    await userEvent
      .setup()
      .click(screen.getByRole('button', { name: 'Cargar e indexar' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Storage no disponible',
    )
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Actualiza la lista antes de reintentar',
    )
  })
  it.each(['light', 'dark'])(
    'respeta el tema %s y muestra índices incompatibles',
    async (theme) => {
      document.documentElement.dataset.theme = theme
      vi.mocked(knowledgeApi.list).mockResolvedValue({
        ...documentPage,
        content: [{ ...qualityDocument, indexCompatible: false }],
      })
      mount()
      expect(
        await screen.findByRole('button', { name: 'Reindexar' }),
      ).toBeInTheDocument()
      expect(
        screen.getByText(/Este índice usa otro modelo/),
      ).toBeInTheDocument()
      expect(document.documentElement.dataset.theme).toBe(theme)
    },
  )
  it('funciona sin configurar RAG y no consulta tablas inexistentes', async () => {
    vi.mocked(knowledgeApi.capabilities).mockResolvedValue({
      ...capabilities,
      enabled: false,
    })
    mount()
    expect(
      await screen.findByText('RAG todavía no está habilitado'),
    ).toBeInTheDocument()
    expect(knowledgeApi.list).not.toHaveBeenCalled()
    expect(screen.queryByLabelText('Seleccionar PDF')).not.toBeInTheDocument()
  })
  it('maneja fallos al consultar capacidades', async () => {
    vi.mocked(knowledgeApi.capabilities).mockRejectedValue(
      new Error('Servidor no disponible'),
    )
    mount()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Servidor no disponible',
    )
  })
})
