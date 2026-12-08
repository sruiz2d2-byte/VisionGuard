import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ReportsPage } from './ReportsPage'
import { consolidatedReport } from '../services/reportsApi'
import { jsonResponse } from '../test/fixtures'

const filename = 'VisionGuard_Reporte_USB_CABLE_2026-12-07.pdf'
const pdfResponse = (disposition = `attachment; filename="${filename}"`) =>
  new Response('%PDF-1.7\nPDF de prueba', {
    headers: {
      'Content-Type': 'application/pdf',
      'Content-Disposition': disposition,
    },
  })
const renderReports = () =>
  render(
    <MemoryRouter>
      <ReportsPage />
    </MemoryRouter>,
  )
const button = () =>
  screen.getByRole('button', { name: 'Generar y descargar PDF' })
const submitted = () =>
  JSON.parse(String(vi.mocked(fetch).mock.calls.at(-1)?.[1]?.body))

describe('reportes consolidados', () => {
  beforeEach(() => {
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
  })
  afterEach(() => vi.useRealTimers())

  it('muestra filtros y contenido activo sin consultar ni duplicar Historial', () => {
    renderReports()
    expect(
      screen.getByRole('heading', { name: 'Reportes de calidad' }),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('Producto')).toHaveValue('')
    expect(screen.getByLabelText('Periodo')).toHaveValue('ALL')
    expect(
      screen.getByLabelText('Incluir gráficas y distribución de defectos'),
    ).toBeChecked()
    expect(
      screen.getByLabelText('Incluir tabla detallada de inspecciones'),
    ).toBeChecked()
    expect(
      screen.getByRole('link', {
        name: 'Ver informes individuales en Historial',
      }),
    ).toHaveAttribute('href', '/historial')
    expect(screen.queryByRole('table')).toBeNull()
    expect(fetch).not.toHaveBeenCalled()
  })

  it.each(['', 'BOX', 'USB_CABLE'])(
    'envía el producto %s y descarga el PDF real por POST',
    async (product) => {
      const user = userEvent.setup()
      vi.mocked(fetch).mockResolvedValue(pdfResponse())
      const downloads: string[] = []
      vi.mocked(HTMLAnchorElement.prototype.click).mockImplementation(function (
        this: HTMLAnchorElement,
      ) {
        downloads.push(this.download)
      })
      renderReports()
      await user.selectOptions(screen.getByLabelText('Producto'), product)
      await user.click(button())
      await waitFor(() => expect(downloads).toEqual([filename]))
      expect(fetch).toHaveBeenCalledWith(
        '/api/reports/consolidated',
        expect.objectContaining({
          method: 'POST',
          headers: {
            Accept: 'application/pdf, application/json',
            'Content-Type': 'application/json',
          },
        }),
      )
      expect(submitted()).toEqual({
        ...(product ? { productType: product } : {}),
        period: 'ALL',
        includeCharts: true,
        includeDetails: true,
      })
      expect(screen.getByRole('status')).toHaveTextContent(
        'Se ha iniciado la descarga',
      )
      expect(document.querySelector('a[download]')).toBeNull()
    },
  )

  it('envía últimos 30 días para resolverlos en la zona de México en el servidor', async () => {
    const user = userEvent.setup()
    vi.mocked(fetch).mockResolvedValue(pdfResponse())
    renderReports()
    await user.selectOptions(screen.getByLabelText('Periodo'), 'LAST_30_DAYS')
    await user.click(button())
    await waitFor(() =>
      expect(HTMLAnchorElement.prototype.click).toHaveBeenCalled(),
    )
    expect(submitted().period).toBe('LAST_30_DAYS')
    expect(submitted().from).toBeUndefined()
  })

  it('valida las dos fechas obligatorias y su orden antes de solicitar el informe', async () => {
    const user = userEvent.setup()
    renderReports()
    await user.selectOptions(screen.getByLabelText('Periodo'), 'CUSTOM')
    await user.click(button())
    expect(screen.getByRole('alert')).toHaveTextContent(
      'fecha inicial y la fecha final',
    )
    fireEvent.change(screen.getByLabelText('Desde'), {
      target: { value: '2026-12-08' },
    })
    await user.click(button())
    expect(fetch).not.toHaveBeenCalled()
    fireEvent.change(screen.getByLabelText('Hasta'), {
      target: { value: '2026-12-07' },
    })
    await user.click(button())
    expect(screen.getByRole('alert')).toHaveTextContent('anterior o igual')
    expect(fetch).not.toHaveBeenCalled()
  })

  it('envía fechas de calendario sin conversión del navegador y omite fechas al cambiar de periodo', async () => {
    const user = userEvent.setup()
    vi.mocked(fetch).mockImplementation(async () => pdfResponse())
    renderReports()
    await user.selectOptions(screen.getByLabelText('Periodo'), 'CUSTOM')
    fireEvent.change(screen.getByLabelText('Desde'), {
      target: { value: '2026-12-01' },
    })
    fireEvent.change(screen.getByLabelText('Hasta'), {
      target: { value: '2026-12-07' },
    })
    await user.click(button())
    await waitFor(() =>
      expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(1),
    )
    expect(submitted()).toMatchObject({
      period: 'CUSTOM',
      from: '2026-12-01',
      to: '2026-12-07',
    })
    await user.selectOptions(screen.getByLabelText('Periodo'), 'ALL')
    await user.click(button())
    await waitFor(() =>
      expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(2),
    )
    expect(submitted().from).toBeUndefined()
    expect(submitted().to).toBeUndefined()
  })

  it.each([
    [false, true],
    [true, false],
    [false, false],
  ])('respeta gráficas %s y detalle %s', async (charts, details) => {
    const user = userEvent.setup()
    vi.mocked(fetch).mockResolvedValue(pdfResponse())
    renderReports()
    if (!charts)
      await user.click(
        screen.getByLabelText('Incluir gráficas y distribución de defectos'),
      )
    if (!details)
      await user.click(
        screen.getByLabelText('Incluir tabla detallada de inspecciones'),
      )
    await user.click(button())
    await waitFor(() =>
      expect(HTMLAnchorElement.prototype.click).toHaveBeenCalled(),
    )
    expect(submitted()).toMatchObject({
      includeCharts: charts,
      includeDetails: details,
    })
  })

  it('bloquea solicitudes duplicadas y muestra progreso hasta recibir el PDF', async () => {
    let resolve!: (response: Response) => void
    vi.mocked(fetch).mockReturnValue(
      new Promise((done) => {
        resolve = done
      }),
    )
    renderReports()
    const form = screen.getByRole('form', { name: 'Configuración del reporte' })
    fireEvent.submit(form)
    fireEvent.submit(form)
    expect(fetch).toHaveBeenCalledTimes(1)
    expect(
      screen.getByRole('button', { name: 'Generando PDF…' }),
    ).toBeDisabled()
    expect(screen.getByLabelText('Producto')).toBeDisabled()
    expect(screen.getByRole('status')).toHaveTextContent(
      'Preparando el informe',
    )
    await act(async () => resolve(pdfResponse()))
    expect(button()).toBeEnabled()
    expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(1)
  })

  it.each([404, 422, 503])(
    'presenta errores HTTP %s sin descargar y permite reintentar',
    async (status) => {
      const user = userEvent.setup()
      vi.mocked(fetch)
        .mockResolvedValueOnce(
          jsonResponse(
            {
              message: 'No hay inspecciones para este periodo.',
              code: 'REPORT_NO_INSPECTIONS',
            },
            status,
          ),
        )
        .mockResolvedValueOnce(pdfResponse())
      renderReports()
      await user.click(button())
      expect(await screen.findByRole('alert')).toHaveTextContent(
        'No hay inspecciones para este periodo.',
      )
      expect(HTMLAnchorElement.prototype.click).not.toHaveBeenCalled()
      await user.click(button())
      await waitFor(() =>
        expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(1),
      )
      expect(screen.queryByRole('alert')).toBeNull()
    },
  )

  it('muestra un error de conexión comprensible', async () => {
    const user = userEvent.setup()
    vi.mocked(fetch).mockRejectedValue(new TypeError('Failed to fetch'))
    renderReports()
    await user.click(button())
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'No se pudo conectar con el servidor',
    )
    expect(HTMLAnchorElement.prototype.click).not.toHaveBeenCalled()
  })

  it('rechaza respuestas vacías, formatos incorrectos y cuerpos interrumpidos', async () => {
    const request = {
      period: 'ALL' as const,
      includeCharts: true,
      includeDetails: true,
    }
    vi.mocked(fetch)
      .mockResolvedValueOnce(
        new Response('', { headers: { 'Content-Type': 'application/pdf' } }),
      )
      .mockResolvedValueOnce(jsonResponse({}))
    await expect(consolidatedReport(request)).rejects.toMatchObject({
      code: 'EMPTY_REPORT',
    })
    await expect(consolidatedReport(request)).rejects.toMatchObject({
      code: 'INVALID_REPORT',
    })
    const broken = pdfResponse()
    vi.spyOn(broken, 'blob').mockRejectedValue(new Error('broken'))
    vi.mocked(fetch).mockResolvedValueOnce(broken)
    await expect(consolidatedReport(request)).rejects.toMatchObject({
      code: 'REPORT_DOWNLOAD_ERROR',
    })
  })

  it('usa un nombre seguro con fecha de México si falta Content-Disposition y libera el objeto', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-12-08T03:00:00Z'))
    vi.mocked(fetch).mockResolvedValue(
      pdfResponse('attachment; filename="../../informe.pdf"'),
    )
    const result = await consolidatedReport({
      productType: 'BOX',
      period: 'ALL',
      includeCharts: true,
      includeDetails: true,
    })
    expect(result.filename).toBe('VisionGuard_Reporte_BOX_2026-12-07.pdf')
    const { saveReport } = await import('../services/reportDownloads')
    saveReport(result)
    expect(URL.createObjectURL).toHaveBeenCalledWith(result.blob)
    expect(URL.revokeObjectURL).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1000)
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:prueba')
  })
})
