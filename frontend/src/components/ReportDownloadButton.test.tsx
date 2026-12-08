import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ReportDownloadButton } from './ReportDownloadButton'
import { InspectionResults } from './InspectionResults'
import { HistoryPage } from '../pages/HistoryPage'
import { inspectionsApi } from '../services/api'
import { downloadInspectionReport } from '../services/reportDownloads'
import { inspection, jsonResponse, page } from '../test/fixtures'

const filename = `VisionGuard_CAJA_2026-12-03_${inspection.inspectionId}.pdf`
const pdfResponse = (disposition = `attachment; filename="${filename}"`) =>
  new Response('%PDF-1.7\nprueba aislada', {
    headers: {
      'Content-Type': 'application/pdf',
      'Content-Disposition': disposition,
    },
  })

describe('contrato y descarga de reportes', () => {
  beforeEach(() => {
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
  })
  afterEach(() => vi.useRealTimers())

  it('solicita el endpoint real y conserva el nombre seguro de Content-Disposition', async () => {
    vi.mocked(fetch).mockResolvedValue(pdfResponse())
    const result = await inspectionsApi.report(inspection.inspectionId)
    expect(fetch).toHaveBeenCalledExactlyOnceWith(
      `/api/inspections/${inspection.inspectionId}/report`,
      { headers: { Accept: 'application/pdf, application/json' } },
    )
    expect(result.filename).toBe(filename)
    expect(result.blob.size).toBeGreaterThan(0)
  })
  it.each([
    'attachment; filename="../../informe.pdf"',
    'attachment; filename="informe.html"',
    '',
  ])('descarta nombres inseguros o ausentes: %s', async (disposition) => {
    vi.mocked(fetch).mockResolvedValue(pdfResponse(disposition))
    expect(
      (await inspectionsApi.report(inspection.inspectionId)).filename,
    ).toBe(`VisionGuard_${inspection.inspectionId}.pdf`)
  })
  it('conserva los errores JSON de una inspección inexistente', async () => {
    vi.mocked(fetch).mockResolvedValue(
      jsonResponse(
        { code: 'INSPECTION_NOT_FOUND', message: 'La inspección no existe.' },
        404,
      ),
    )
    await expect(
      inspectionsApi.report(inspection.inspectionId),
    ).rejects.toMatchObject({
      status: 404,
      code: 'INSPECTION_NOT_FOUND',
      message: 'La inspección no existe.',
    })
  })
  it('rechaza respuestas que no sean PDF y documentos vacíos', async () => {
    vi.mocked(fetch)
      .mockResolvedValueOnce(jsonResponse({}))
      .mockResolvedValueOnce(
        new Response('', { headers: { 'Content-Type': 'application/pdf' } }),
      )
    await expect(
      inspectionsApi.report(inspection.inspectionId),
    ).rejects.toMatchObject({ code: 'INVALID_REPORT' })
    await expect(
      inspectionsApi.report(inspection.inspectionId),
    ).rejects.toMatchObject({ code: 'EMPTY_REPORT' })
  })
  it('inicia una descarga y libera el enlace y el objeto temporal', async () => {
    vi.useFakeTimers()
    vi.mocked(fetch).mockResolvedValue(pdfResponse())
    const downloads: { filename: string; href: string }[] = []
    vi.mocked(HTMLAnchorElement.prototype.click).mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      downloads.push({ filename: this.download, href: this.href })
    })
    await downloadInspectionReport(inspection.inspectionId)
    expect(downloads).toEqual([{ filename, href: 'blob:prueba' }])
    expect(document.querySelector('a[download]')).toBeNull()
    expect(URL.revokeObjectURL).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1000)
    expect(URL.revokeObjectURL).toHaveBeenCalledExactlyOnceWith('blob:prueba')
  })
  it('bloquea clics duplicados y muestra el progreso de generación', async () => {
    const user = userEvent.setup()
    let resolve!: (response: Response) => void
    vi.mocked(fetch).mockReturnValue(
      new Promise((done) => {
        resolve = done
      }),
    )
    render(
      <ReportDownloadButton
        id={inspection.inspectionId}
        boxId={inspection.boxId}
      />,
    )
    await user.dblClick(screen.getByRole('button', { name: /Descargar PDF/ }))
    expect(screen.getByRole('button')).toBeDisabled()
    expect(screen.getByRole('status')).toHaveTextContent('Generando PDF')
    expect(fetch).toHaveBeenCalledTimes(1)
    await act(async () => resolve(pdfResponse()))
    await waitFor(() => expect(screen.getByRole('button')).toBeEnabled())
    expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(1)
  })
  it('comparte la solicitud y descarga entre dos botones de la misma inspección', async () => {
    const user = userEvent.setup()
    let resolve!: (response: Response) => void
    vi.mocked(fetch).mockReturnValue(
      new Promise((done) => {
        resolve = done
      }),
    )
    render(
      <>
        <ReportDownloadButton
          id={inspection.inspectionId}
          boxId={inspection.boxId}
        />
        <ReportDownloadButton
          id={inspection.inspectionId}
          boxId={inspection.boxId}
          compact
        />
      </>,
    )
    const buttons = screen.getAllByRole('button')
    await user.click(buttons[0])
    await user.click(buttons[1])
    expect(fetch).toHaveBeenCalledTimes(1)
    await act(async () => resolve(pdfResponse()))
    await waitFor(() => expect(buttons[0]).toBeEnabled())
    expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(1)
  })
  it('muestra un error de Storage y permite volver a intentarlo', async () => {
    const user = userEvent.setup()
    vi.mocked(fetch)
      .mockResolvedValueOnce(
        jsonResponse(
          {
            code: 'REPORT_IMAGE_UNAVAILABLE',
            message: 'No se pudo recuperar la fotografía guardada.',
          },
          502,
        ),
      )
      .mockResolvedValueOnce(pdfResponse())
    render(
      <ReportDownloadButton
        id={inspection.inspectionId}
        boxId={inspection.boxId}
      />,
    )
    await user.click(screen.getByRole('button'))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'No se pudo recuperar la fotografía guardada.',
    )
    expect(HTMLAnchorElement.prototype.click).not.toHaveBeenCalled()
    await user.click(screen.getByRole('button'))
    await waitFor(() =>
      expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(1),
    )
    expect(screen.queryByRole('alert')).toBeNull()
  })
  it('los resultados guardados ofrecen la descarga sin alterar el aviso de IA', () => {
    render(<InspectionResults inspection={inspection} />)
    expect(
      screen.getByRole('button', { name: /Descargar PDF/ }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/no sustituyen una revisión humana/),
    ).toBeInTheDocument()
  })
  it('Historial conserva búsqueda, filtros, paginación y descargas individuales', async () => {
    const user = userEvent.setup()
    const list = vi
      .spyOn(inspectionsApi, 'list')
      .mockImplementation(async (filters) => ({
        ...page,
        page: filters?.page ?? 0,
        totalPages: 2,
        totalElements: 12,
        first: !filters?.page,
        last: filters?.page === 1,
      }))
    render(
      <MemoryRouter>
        <HistoryPage />
      </MemoryRouter>,
    )
    expect(
      await screen.findByRole('button', { name: /Descargar PDF/ }),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Siguiente' }))
    await waitFor(() =>
      expect(list).toHaveBeenLastCalledWith(
        expect.objectContaining({ page: 1 }),
        expect.any(AbortSignal),
      ),
    )
    await user.type(
      screen.getByLabelText('Identificador de producto'),
      'CAJA-PRUEBA',
    )
    await user.selectOptions(
      screen.getByLabelText('Estado preliminar'),
      'DEFECTS_DETECTED',
    )
    await user.selectOptions(screen.getByLabelText('Gravedad'), 'HIGH')
    fireEvent.change(screen.getByLabelText('Desde'), {
      target: { value: '2026-12-01' },
    })
    fireEvent.change(screen.getByLabelText('Hasta'), {
      target: { value: '2026-12-03' },
    })
    await user.click(screen.getByRole('button', { name: 'Buscar' }))
    await waitFor(() =>
      expect(list).toHaveBeenLastCalledWith(
        expect.objectContaining({
          page: 0,
          boxId: 'CAJA-PRUEBA',
          preliminaryStatus: 'DEFECTS_DETECTED',
          estimatedSeverity: 'HIGH',
        }),
        expect.any(AbortSignal),
      ),
    )
    expect(list.mock.calls.at(-1)?.[0]?.from).toBe(
      new Date(2026, 11, 1).toISOString(),
    )
    expect(list.mock.calls.at(-1)?.[0]?.to).toBe(
      new Date(2026, 11, 3, 23, 59, 59, 999).toISOString(),
    )
  })
})
