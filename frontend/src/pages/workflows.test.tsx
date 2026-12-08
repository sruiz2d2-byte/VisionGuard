import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AnalysisProvider } from '../components/AnalysisProvider'
import { InspectionImage } from '../components/InspectionImage'
import { inspectionsApi } from '../services/api'
import { inspection, jsonResponse, page, stats } from '../test/fixtures'
import { ComingSoonPage } from './ComingSoonPage'
import { DashboardPage } from './DashboardPage'
import { DetailPage } from './DetailPage'
import { HistoryPage } from './HistoryPage'
import { ReportsPage } from './ReportsPage'
import { NewInspectionPage } from './NewInspectionPage'

// Conserva las gráficas reales con dimensiones fijas para un DOM sin layout.
vi.mock('recharts', async (importOriginal) => {
  const original = await importOriginal<typeof import('recharts')>()
  const { cloneElement } = await import('react')
  return {
    ...original,
    ResponsiveContainer: ({ children }: { children: React.ReactElement }) =>
      cloneElement(children, { width: 500, height: 230 } as object),
  }
})

function renderNew() {
  return render(
    <MemoryRouter>
      <AnalysisProvider>
        <NewInspectionPage />
      </AnalysisProvider>
    </MemoryRouter>,
  )
}
function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (error: Error) => void
  const promise = new Promise<T>((done, fail) => {
    resolve = done
    reject = fail
  })
  return { promise, resolve, reject }
}
function mockImageDecoder(width = 1000, height = 1000, broken = false) {
  vi.stubGlobal(
    'Image',
    class {
      naturalWidth = width
      naturalHeight = height
      onload: (() => void) | null = null
      onerror: (() => void) | null = null
      set src(value: string) {
        void value
        queueMicrotask(() => (broken ? this.onerror?.() : this.onload?.()))
      }
    },
  )
}

describe('dashboard', () => {
  it('filtra indicadores, evolución y recientes por USB y permite volver a ambos productos', async () => {
    const user = userEvent.setup()
    const statsCall = vi.spyOn(inspectionsApi, 'stats').mockResolvedValue(stats)
    const listCall = vi.spyOn(inspectionsApi, 'list').mockResolvedValue(page)
    render(
      <MemoryRouter>
        <DashboardPage />
      </MemoryRouter>,
    )
    await screen.findByText('30 %')
    statsCall.mockClear()
    listCall.mockClear()
    await user.selectOptions(screen.getByLabelText('Producto'), 'USB_CABLE')
    await waitFor(() => expect(statsCall).toHaveBeenCalledTimes(2))
    expect(
      statsCall.mock.calls.every(
        ([filters]) => filters?.productType === 'USB_CABLE',
      ),
    ).toBe(true)
    expect(listCall).toHaveBeenLastCalledWith(
      expect.objectContaining({ productType: 'USB_CABLE' }),
      expect.any(AbortSignal),
    )
    expect(screen.getByRole('link', { name: 'Ver historial' })).toHaveAttribute(
      'href',
      '/historial?productType=USB_CABLE',
    )
    await user.selectOptions(screen.getByLabelText('Producto'), '')
    await waitFor(() =>
      expect(listCall).toHaveBeenLastCalledWith(
        expect.objectContaining({ productType: '' }),
        expect.any(AbortSignal),
      ),
    )
  })
  it('muestra indicadores reales y aplica el mismo período a estadísticas y recientes', async () => {
    const user = userEvent.setup()
    const statsCall = vi.spyOn(inspectionsApi, 'stats').mockResolvedValue(stats)
    const listCall = vi.spyOn(inspectionsApi, 'list').mockResolvedValue(page)
    render(
      <MemoryRouter>
        <DashboardPage />
      </MemoryRouter>,
    )
    expect(await screen.findByText('30 %')).toBeInTheDocument()
    expect(screen.getByText('CAJA-PRUEBA')).toBeInTheDocument()
    expect(screen.getByText(/Los días se agrupan en UTC/)).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: 'Defectos por tipo' }),
    ).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Desde'), {
      target: { value: '2026-12-01' },
    })
    fireEvent.change(screen.getByLabelText('Hasta'), {
      target: { value: '2026-12-03' },
    })
    await user.click(screen.getByRole('button', { name: 'Aplicar período' }))
    // Una consulta general inicial, una de evolución y otra al aplicar el filtro general.
    await waitFor(() => expect(statsCall).toHaveBeenCalledTimes(3))
    const sent = {
      productType: '',
      from: new Date(2026, 11, 1).toISOString(),
      to: new Date(2026, 11, 3, 23, 59, 59, 999).toISOString(),
    }
    expect(statsCall).toHaveBeenLastCalledWith(sent, expect.any(AbortSignal))
    expect(listCall.mock.calls[1][0]).toEqual({ ...sent, page: 0, size: 5 })
  })
  it('explica el caso sin inspecciones evaluables', async () => {
    vi.spyOn(inspectionsApi, 'stats').mockResolvedValue({
      ...stats,
      noVisibleDefects: 0,
      defectsDetected: 0,
    })
    vi.spyOn(inspectionsApi, 'list').mockResolvedValue({ ...page, content: [] })
    render(
      <MemoryRouter>
        <DashboardPage />
      </MemoryRouter>,
    )
    expect(
      await screen.findByText('Sin inspecciones evaluables'),
    ).toBeInTheDocument()
    expect(screen.getByText('—')).toBeInTheDocument()
  })
  it('los períodos rápidos no cambian indicadores, distribuciones ni inspecciones recientes', async () => {
    const user = userEvent.setup()
    const statsCall = vi.spyOn(inspectionsApi, 'stats').mockResolvedValue(stats)
    const listCall = vi.spyOn(inspectionsApi, 'list').mockResolvedValue(page)
    render(
      <MemoryRouter>
        <DashboardPage />
      </MemoryRouter>,
    )
    await screen.findByText('30 %')
    await user.selectOptions(
      screen.getByRole('combobox', { name: 'Período de evolución' }),
      '7d',
    )
    await waitFor(() => expect(statsCall).toHaveBeenCalledTimes(3))
    expect(
      statsCall.mock.calls.filter(
        ([filters]) => !filters?.from && !filters?.to,
      ),
    ).toHaveLength(1)
    expect(listCall).toHaveBeenCalledTimes(1)
    expect(screen.getByText('30 %')).toBeInTheDocument()
    expect(screen.getByText('CAJA-PRUEBA')).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: 'Defectos por tipo' }),
    ).toBeInTheDocument()
  })
})

describe('historial con paginación del servidor', () => {
  it('mantiene el filtro USB de la URL al paginar y muestra el tipo del registro', async () => {
    const user = userEvent.setup()
    const list = vi
      .spyOn(inspectionsApi, 'list')
      .mockResolvedValue({
        ...page,
        totalPages: 2,
        last: false,
        content: [
          { ...page.content[0], productType: 'USB_CABLE', boxId: 'USB-1' },
        ],
      })
    render(
      <MemoryRouter initialEntries={['/historial?productType=USB_CABLE']}>
        <HistoryPage />
      </MemoryRouter>,
    )
    await screen.findByText('USB-1')
    expect(screen.getByLabelText('Producto')).toHaveValue('USB_CABLE')
    await user.click(screen.getByRole('button', { name: 'Siguiente' }))
    await waitFor(() =>
      expect(list).toHaveBeenLastCalledWith(
        expect.objectContaining({ productType: 'USB_CABLE', page: 1 }),
        expect.any(AbortSignal),
      ),
    )
  })
  it('admite varias inspecciones por caja y envía filtros, página y limpieza al backend', async () => {
    const user = userEvent.setup()
    const list = vi
      .spyOn(inspectionsApi, 'list')
      .mockImplementation(async (filters) => ({
        ...page,
        content: [
          page.content[0],
          {
            ...page.content[0],
            inspectionId: '00000000-0000-4000-8000-000000000002',
          },
        ],
        page: filters?.page ?? 0,
        totalElements: 22,
        totalPages: 3,
        first: !filters?.page,
        last: filters?.page === 2,
      }))
    render(
      <MemoryRouter>
        <HistoryPage />
      </MemoryRouter>,
    )
    expect(await screen.findAllByText('CAJA-PRUEBA')).toHaveLength(2)
    await user.click(screen.getByRole('button', { name: 'Siguiente' }))
    await waitFor(() =>
      expect(list).toHaveBeenLastCalledWith(
        expect.objectContaining({ page: 1, size: 10 }),
        expect.any(AbortSignal),
      ),
    )
    await screen.findByText('Página 2 de 3')
    await user.type(
      screen.getByLabelText('Identificador de producto'),
      'CAJA-PRUEBA',
    )
    await user.selectOptions(
      screen.getByLabelText('Estado preliminar'),
      'DEFECTS_DETECTED',
    )
    await user.selectOptions(screen.getByLabelText('Gravedad'), 'HIGH')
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
    await user.click(screen.getByRole('button', { name: 'Limpiar filtros' }))
    await waitFor(() =>
      expect(list).toHaveBeenLastCalledWith(
        expect.objectContaining({
          page: 0,
          boxId: '',
          preliminaryStatus: '',
          estimatedSeverity: '',
        }),
        expect.any(AbortSignal),
      ),
    )
    expect(screen.getByLabelText('Identificador de producto')).toHaveValue('')
  })
  it('muestra la carga, permite recuperarse de errores y explica la ausencia de resultados', async () => {
    const user = userEvent.setup()
    const response = deferred<typeof page>()
    vi.spyOn(inspectionsApi, 'list')
      .mockReturnValueOnce(response.promise)
      .mockResolvedValue({
        ...page,
        content: [],
        totalElements: 0,
        totalPages: 0,
      })
    render(
      <MemoryRouter>
        <HistoryPage />
      </MemoryRouter>,
    )
    expect(screen.getByRole('status')).toHaveTextContent('Cargando historial')
    await act(async () => response.reject(new Error('Servicio no disponible')))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Servicio no disponible',
    )
    await user.click(screen.getByRole('button', { name: 'Reintentar' }))
    expect(
      await screen.findByText('No se encontraron inspecciones'),
    ).toBeInTheDocument()
  })
})

describe('nueva inspección', () => {
  it('selecciona USB, muestra categorías y límites visuales y conserva el producto del resultado', async () => {
    mockImageDecoder()
    const user = userEvent.setup()
    const usb = {
      ...inspection,
      boxId: 'USB-1',
      productType: 'USB_CABLE' as const,
      defects: [
        {
          type: 'INSULATION_DAMAGE' as const,
          estimatedSeverity: 'HIGH' as const,
          approximateLocation: 'Cable',
          description: 'Aislamiento roto',
        },
      ],
    }
    const analyze = vi.spyOn(inspectionsApi, 'analyze').mockResolvedValue(usb)
    renderNew()
    expect(screen.getByLabelText('Producto')).toHaveValue('BOX')
    await user.selectOptions(screen.getByLabelText('Producto'), 'USB_CABLE')
    expect(screen.getByText(/Conductores expuestos/)).toBeInTheDocument()
    expect(
      screen.getByText(/no verifica carga, transmisión de datos/),
    ).toBeInTheDocument()
    expect(screen.queryByText(/Abolladuras, roturas/)).not.toBeInTheDocument()
    await user.type(screen.getByLabelText(/Identificador de producto/), 'USB-1')
    const photo = new File(['photo'], 'usb.png', { type: 'image/png' })
    await user.upload(screen.getByLabelText('Seleccionar fotografía'), photo)
    await user.click(screen.getByRole('button', { name: 'Analizar cable USB' }))
    await screen.findByRole('heading', { name: 'Resultado de inspección' })
    expect(analyze).toHaveBeenCalledExactlyOnceWith('USB-1', photo, 'USB_CABLE')
    expect(screen.getByText('Cable USB · Identificador')).toBeInTheDocument()
    expect(screen.getByText('Aislamiento roto')).toBeInTheDocument()
  })
  beforeEach(() => {
    mockImageDecoder()
    vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:prueba')
    vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})
  })
  it('valida campos obligatorios sin llamar al backend', async () => {
    const user = userEvent.setup()
    const analyze = vi.spyOn(inspectionsApi, 'analyze')
    renderNew()
    await user.click(screen.getByRole('button', { name: 'Analizar caja' }))
    expect(screen.getAllByRole('alert')).toHaveLength(2)
    expect(analyze).not.toHaveBeenCalled()
  })
  it('rechaza archivos incompatibles y mayores de 5 MiB', async () => {
    renderNew()
    const input = screen.getByLabelText('Seleccionar fotografía')
    fireEvent.change(input, {
      target: {
        files: [new File(['x'], 'caja.pdf', { type: 'application/pdf' })],
      },
    })
    expect(await screen.findByRole('alert')).toHaveTextContent('JPG o PNG')
    fireEvent.change(input, {
      target: {
        files: [
          new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'caja.png', {
            type: 'image/png',
          }),
        ],
      },
    })
    expect(await screen.findByRole('alert')).toHaveTextContent('5 MiB')
  })
  it('rechaza imágenes dañadas o con más de 20 millones de píxeles', async () => {
    mockImageDecoder(6000, 4000)
    renderNew()
    fireEvent.change(screen.getByLabelText('Seleccionar fotografía'), {
      target: { files: [new File(['x'], 'caja.png', { type: 'image/png' })] },
    })
    expect(await screen.findByRole('alert')).toHaveTextContent('20 millones')
    mockImageDecoder(0, 0, true)
    fireEvent.change(screen.getByLabelText('Seleccionar fotografía'), {
      target: { files: [new File(['x'], 'rota.png', { type: 'image/png' })] },
    })
    expect(await screen.findByRole('alert')).toHaveTextContent('dañado')
  })
  it('previsualiza, evita duplicados durante el análisis y muestra el resultado guardado', async () => {
    const user = userEvent.setup()
    const response = deferred<typeof inspection>()
    const analyze = vi
      .spyOn(inspectionsApi, 'analyze')
      .mockReturnValue(response.promise)
    renderNew()
    await user.type(
      screen.getByLabelText(/Identificador de caja/),
      'CAJA-PRUEBA',
    )
    const image = new File(['photo'], 'caja.png', { type: 'image/png' })
    await user.upload(screen.getByLabelText('Seleccionar fotografía'), image)
    expect(
      await screen.findByAltText('Vista previa de la fotografía seleccionada'),
    ).toBeInTheDocument()
    await user.dblClick(screen.getByRole('button', { name: 'Analizar caja' }))
    expect(screen.getByRole('button', { name: 'Analizando…' })).toBeDisabled()
    expect(analyze).toHaveBeenCalledExactlyOnceWith('CAJA-PRUEBA', image, 'BOX')
    await act(async () => response.resolve(inspection))
    expect(
      await screen.findByRole('heading', { name: 'Resultado de inspección' }),
    ).toBeInTheDocument()
    expect(screen.getByText('Esquina superior derecha')).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: 'Abrir detalle guardado' }),
    ).toHaveAttribute('href', `/inspecciones/${inspection.inspectionId}`)
    expect(
      screen.getByText(/no sustituyen una revisión humana/),
    ).toBeInTheDocument()
  })
  it('acepta drag and drop de una fotografía', async () => {
    renderNew()
    const zone = screen
      .getByText('Arrastra tu fotografía aquí')
      .closest('.drop-zone')!
    fireEvent.drop(zone, {
      dataTransfer: {
        files: [new File(['x'], 'caja.jpg', { type: 'image/jpeg' })],
      },
    })
    expect(await screen.findByText('caja.jpg')).toBeInTheDocument()
  })
  it('mantiene el bloqueo al cambiar de ruta y no reintenta automáticamente un POST fallido', async () => {
    const user = userEvent.setup()
    const response = deferred<Response>()
    vi.mocked(fetch).mockReturnValue(response.promise)
    const view = render(
      <MemoryRouter>
        <AnalysisProvider>
          <NewInspectionPage key="primera" />
        </AnalysisProvider>
      </MemoryRouter>,
    )
    await user.type(
      screen.getByLabelText(/Identificador de caja/),
      'CAJA-PRUEBA',
    )
    await user.upload(
      screen.getByLabelText('Seleccionar fotografía'),
      new File(['x'], 'caja.png', { type: 'image/png' }),
    )
    await screen.findByAltText('Vista previa de la fotografía seleccionada')
    await user.click(screen.getByRole('button', { name: 'Analizar caja' }))
    view.rerender(
      <MemoryRouter>
        <AnalysisProvider>
          <NewInspectionPage key="segunda" />
        </AnalysisProvider>
      </MemoryRouter>,
    )
    expect(screen.getByRole('button', { name: 'Analizando…' })).toBeDisabled()
    await act(async () =>
      response.resolve(
        jsonResponse(
          {
            message: 'Servicio temporalmente no disponible',
            code: 'TEMPORARY',
          },
          503,
        ),
      ),
    )
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Revisa el historial antes de volver a enviar',
    )
    expect(fetch).toHaveBeenCalledTimes(1)
  })
})

describe('detalle y fotografía', () => {
  it('muestra modelo, UUID, resultados y foto a través de la API', async () => {
    vi.spyOn(inspectionsApi, 'detail').mockResolvedValue(inspection)
    render(
      <MemoryRouter
        initialEntries={[`/inspecciones/${inspection.inspectionId}`]}
      >
        <Routes>
          <Route path="/inspecciones/:id" element={<DetailPage />} />
        </Routes>
      </MemoryRouter>,
    )
    expect(await screen.findByText('modelo-de-prueba')).toBeInTheDocument()
    expect(screen.getByText(inspection.inspectionId)).toBeInTheDocument()
    expect(screen.getByText('Esquina superior derecha')).toBeInTheDocument()
    expect(
      screen.getByAltText('Fotografía original del producto CAJA-PRUEBA'),
    ).toHaveAttribute(
      'src',
      `/api/inspections/${inspection.inspectionId}/image`,
    )
  })
  it('conserva resultados de inspecciones antiguas sin foto', async () => {
    vi.spyOn(inspectionsApi, 'detail').mockResolvedValue({
      ...inspection,
      imagePath: null,
      aiModel: null,
    })
    render(
      <MemoryRouter initialEntries={['/inspecciones/old']}>
        <Routes>
          <Route path="/inspecciones/:id" element={<DetailPage />} />
        </Routes>
      </MemoryRouter>,
    )
    expect(
      await screen.findByText('Sin fotografía asociada'),
    ).toBeInTheDocument()
    expect(screen.getByText('No registrado')).toBeInTheDocument()
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
  })
  it('trata errores de imagen sin perder el detalle y permite reintentar', async () => {
    const user = userEvent.setup()
    render(
      <InspectionImage
        id={inspection.inspectionId}
        boxId="CAJA-PRUEBA"
        available
      />,
    )
    fireEvent.error(screen.getByRole('img'))
    expect(
      screen.getByText('No se pudo cargar la fotografía'),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Reintentar imagen' }))
    expect(screen.getByRole('img')).toBeInTheDocument()
  })
})

describe('reportes individuales y asistente pendiente', () => {
  it('el asistente solo informa que está próximamente disponible', () => {
    render(
      <MemoryRouter>
        <ComingSoonPage />
      </MemoryRouter>,
    )
    expect(screen.getByText('Próximamente')).toBeInTheDocument()
    expect(screen.queryByRole('textbox')).toBeNull()
    expect(fetch).not.toHaveBeenCalled()
  })
  it('Reportes ofrece configuración consolidada y acceso a los informes individuales en Historial', () => {
    vi.spyOn(inspectionsApi, 'list').mockResolvedValue(page)
    render(
      <MemoryRouter>
        <ReportsPage />
      </MemoryRouter>,
    )
    expect(
      screen.getByRole('heading', { name: 'Reportes de calidad' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Generar y descargar PDF' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: 'Ver informes individuales en Historial' }),
    ).toHaveAttribute('href', '/historial')
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    expect(screen.queryByText('Próximamente')).not.toBeInTheDocument()
  })
})
