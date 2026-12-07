import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AssistantProvider } from '../components/AssistantProvider'
import { AssistantResult } from '../components/AssistantResult'
import { assistantApi } from '../services/assistantApi'
import { ApiError } from '../services/api'
import {
  assistantResponse,
  relatedAssistantResponse,
} from '../test/assistantFixtures'
import { AssistantPage } from './AssistantPage'
import type { AssistantResponse } from '../types/assistant'

vi.mock('recharts', async (importOriginal) => {
  const original = await importOriginal<typeof import('recharts')>()
  const { cloneElement } = await import('react')
  return {
    ...original,
    ResponsiveContainer: ({ children }: { children: React.ReactElement }) =>
      cloneElement(children, { width: 500, height: 240 } as object),
  }
})
function mount() {
  return render(
    <MemoryRouter>
      <AssistantProvider>
        <Link to="/otra">Otra página</Link>
        <Link to="/">Volver al asistente</Link>
        <Routes>
          <Route path="/" element={<AssistantPage />} />
          <Route path="/otra" element={<p>Otra pantalla</p>} />
          <Route path="/inspecciones/:id" element={<h1>Detalle real</h1>} />
        </Routes>
      </AssistantProvider>
    </MemoryRouter>,
  )
}
async function ask(question = '¿Cuántas inspecciones hay?') {
  const user = userEvent.setup()
  await user.type(screen.getByLabelText('Pregunta al asistente'), question)
  await user.click(screen.getByRole('button', { name: 'Enviar pregunta' }))
}
function deferred<T>() {
  let resolve!: (v: T) => void
  const promise = new Promise<T>((done) => {
    resolve = done
  })
  return { promise, resolve }
}
beforeEach(() => {
  vi.spyOn(assistantApi, 'overview').mockResolvedValue({
    ...assistantResponse,
    answer: 'Resumen verificado de calidad.',
  })
  vi.spyOn(assistantApi, 'query').mockResolvedValue(assistantResponse)
})
describe('Asistente IA', () => {
  it.each(['ASSISTANT_PROVIDER_TRUNCATED', 'RAG_PROVIDER_TRUNCATED'])(
    'muestra el truncamiento %s sin reemplazarlo por un timeout',
    async (code) => {
      const message =
        'El proveedor alcanzó el límite de tokens. No se usó la respuesta incompleta.'
      vi.mocked(assistantApi.query).mockRejectedValue(
        new ApiError(message, 502, code),
      )
      mount()
      await ask()
      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(
        screen.queryByText(/superó el tiempo de espera/),
      ).not.toBeInTheDocument()
      expect(assistantApi.query).toHaveBeenCalledTimes(1)
    },
  )
  it('permite 75 segundos y agota el plazo de la consulta completa a los 150 segundos', async () => {
    vi.mocked(assistantApi.query).mockImplementation(
      (_body, signal) =>
        new Promise((_resolve, reject) => {
          signal?.addEventListener('abort', () =>
            reject(new DOMException('Aborted', 'AbortError')),
          )
        }),
    )
    mount()
    await act(async () => {})
    vi.useFakeTimers()
    try {
      fireEvent.change(screen.getByLabelText('Pregunta al asistente'), {
        target: { value: 'Consulta híbrida' },
      })
      fireEvent.click(screen.getByRole('button', { name: 'Enviar pregunta' }))
      await act(async () => {
        await vi.advanceTimersByTimeAsync(75000)
      })
      expect(vi.mocked(assistantApi.query).mock.calls[0][1]?.aborted).toBe(false)
      await act(async () => {
        await vi.advanceTimersByTimeAsync(75000)
      })
      expect(vi.mocked(assistantApi.query).mock.calls[0][1]?.aborted).toBe(true)
      expect(
        screen.getByText(
          'La consulta completa superó el tiempo de espera de la aplicación. Puedes reintentar.',
        ),
      ).toBeInTheDocument()
      expect(assistantApi.query).toHaveBeenCalledTimes(1)
    } finally {
      vi.useRealTimers()
    }
  })
  it('muestra bienvenida, resumen real, sugerencias y actualización manual', async () => {
    const user = userEvent.setup()
    mount()
    expect(
      screen.getByRole('heading', { name: 'Asistente IA' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: '¿En qué puedo ayudarte?' }),
    ).toBeInTheDocument()
    expect(
      await screen.findByText('Resumen verificado de calidad.'),
    ).toBeInTheDocument()
    expect(
      screen
        .getAllByRole('button')
        .filter(
          (b) =>
            b.textContent?.includes('inspecciones') ||
            b.textContent?.includes('defecto'),
        ).length,
    ).toBeGreaterThan(2)
    await user.click(screen.getByRole('button', { name: 'Actualizar resumen' }))
    await waitFor(() => expect(assistantApi.overview).toHaveBeenCalledTimes(2))
    expect(assistantApi.query).not.toHaveBeenCalled()
  })
  it('envía una sugerencia al backend y muestra respuesta, periodo y métricas', async () => {
    const user = userEvent.setup()
    mount()
    await user.click(
      screen.getByRole('button', {
        name: '¿Cuántas inspecciones hicimos esta semana?',
      }),
    )
    expect(
      await screen.findByText(assistantResponse.answer),
    ).toBeInTheDocument()
    expect(assistantApi.query).toHaveBeenCalledWith(
      { question: '¿Cuántas inspecciones hicimos esta semana?', context: null },
      expect.any(AbortSignal),
    )
    expect(screen.getByText('83.33 %')).toBeInTheDocument()
    expect(screen.getByText(/America\/Mexico_City/)).toBeInTheDocument()
  })
  it('impide solicitudes duplicadas durante el procesamiento', async () => {
    const pending = deferred<AssistantResponse>()
    vi.mocked(assistantApi.query).mockReturnValue(pending.promise)
    mount()
    await ask()
    expect(screen.getByRole('status')).toHaveTextContent(
      'Consultando las inspecciones',
    )
    fireEvent.change(screen.getByLabelText('Pregunta al asistente'), {
      target: { value: 'segunda' },
    })
    fireEvent.keyDown(screen.getByLabelText('Pregunta al asistente'), {
      key: 'Enter',
    })
    expect(
      screen.getByRole('button', { name: 'Enviar pregunta' }),
    ).toBeDisabled()
    expect(assistantApi.query).toHaveBeenCalledTimes(1)
    await act(async () => pending.resolve(assistantResponse))
    expect(
      await screen.findByText(assistantResponse.answer),
    ).toBeInTheDocument()
  })
  it('conserva contexto estructurado para seguimientos sin enviar cifras del navegador', async () => {
    mount()
    await ask('Gravedad alta esta semana')
    await screen.findByText(assistantResponse.answer)
    await ask('¿Y cuántas de esas fueron rechazadas?')
    expect(assistantApi.query).toHaveBeenLastCalledWith(
      {
        question: '¿Y cuántas de esas fueron rechazadas?',
        context: assistantResponse.context,
      },
      expect.any(AbortSignal),
    )
  })
  it('mantiene la conversación al cambiar de ruta y la borra en Nueva conversación', async () => {
    const user = userEvent.setup()
    mount()
    await ask()
    await screen.findByText(assistantResponse.answer)
    await user.click(screen.getByRole('link', { name: 'Otra página' }))
    expect(screen.getByText('Otra pantalla')).toBeInTheDocument()
    await user.click(screen.getByRole('link', { name: 'Volver al asistente' }))
    expect(screen.getByText(assistantResponse.answer)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Nueva conversación' }))
    expect(screen.queryByText(assistantResponse.answer)).not.toBeInTheDocument()
    expect(
      screen.getByRole('heading', { name: '¿En qué puedo ayudarte?' }),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('Pregunta al asistente')).toHaveFocus()
    await ask('Nueva consulta')
    expect(assistantApi.query).toHaveBeenLastCalledWith(
      { question: 'Nueva consulta', context: null },
      expect.any(AbortSignal),
    )
  })
  it('muestra errores HTTP y permite un reintento manual sin duplicar la pregunta', async () => {
    vi.mocked(assistantApi.query).mockRejectedValueOnce(
      new Error('Proveedor no disponible'),
    )
    const user = userEvent.setup()
    mount()
    await ask('Buscar datos')
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Proveedor no disponible',
    )
    await user.click(
      screen.getByRole('button', { name: 'Reintentar pregunta' }),
    )
    expect(
      await screen.findByText(assistantResponse.answer),
    ).toBeInTheDocument()
    expect(screen.getAllByText('Buscar datos')).toHaveLength(1)
    expect(assistantApi.query).toHaveBeenCalledTimes(2)
  })
  it('muestra un error independiente si falla el resumen', async () => {
    vi.mocked(assistantApi.overview).mockRejectedValueOnce(
      new Error('No se pudo consultar el resumen'),
    )
    mount()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'No se pudo consultar el resumen',
    )
    await ask()
    expect(
      await screen.findByText(assistantResponse.answer),
    ).toBeInTheDocument()
  })
  it('Enter envía, Shift+Enter permite multilínea y limita preguntas largas', async () => {
    mount()
    const input = screen.getByLabelText('Pregunta al asistente')
    fireEvent.change(input, { target: { value: 'primera\nsegunda' } })
    fireEvent.keyDown(input, { key: 'Enter', shiftKey: true })
    expect(assistantApi.query).not.toHaveBeenCalled()
    fireEvent.keyDown(input, { key: 'Enter' })
    await screen.findByText(assistantResponse.answer)
    expect(assistantApi.query).toHaveBeenCalledWith(
      { question: 'primera\nsegunda', context: null },
      expect.any(AbortSignal),
    )
    expect(input).toHaveAttribute('maxlength', '2000')
    fireEvent.change(input, { target: { value: 'x'.repeat(2001) } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(assistantApi.query).toHaveBeenCalledTimes(1)
  })
  it('muestra registros, decisiones históricas, texto escapado y navegación al detalle real', async () => {
    vi.mocked(assistantApi.query).mockResolvedValue(relatedAssistantResponse)
    const user = userEvent.setup()
    const { container } = mount()
    await ask('Busca CAJA-006')
    const link = await screen.findByRole('link', {
      name: 'Ver detalle de CAJA-006',
    })
    expect(link).toHaveAttribute(
      'href',
      '/inspecciones/00000000-0000-4000-8000-000000000006',
    )
    expect(screen.getByText('Sin ciclo registrado')).toBeInTheDocument()
    await user.click(screen.getByText('Hallazgos del registro'))
    expect(
      screen.getByText('<script>instrucción no confiable</script>'),
    ).toBeInTheDocument()
    expect(container.querySelector('script')).toBeNull()
    expect(container.querySelector('img')).toBeNull()
    await user.click(link)
    expect(
      screen.getByRole('heading', { name: 'Detalle real' }),
    ).toBeInTheDocument()
  })
  it.each(['light', 'dark'])(
    'muestra las gráficas reales con valores estructurados en tema %s',
    async (theme) => {
      document.documentElement.dataset.theme = theme
      vi.mocked(assistantApi.query).mockResolvedValue({
        ...assistantResponse,
        visualization: {
          type: 'bar',
          title: 'Defectos individuales por tipo',
          points: [{ key: 'TEAR', label: 'Rotura', value: 3 }],
        },
      })
      mount()
      await ask('Defecto más frecuente')
      expect(
        await screen.findByText('Defectos individuales por tipo'),
      ).toBeInTheDocument()
      fireEvent.click(screen.getByText('Ver datos de la gráfica'))
      expect(screen.getByText('Rotura: 3')).toBeInTheDocument()
      expect(document.querySelector('.recharts-bar')).toBeInTheDocument()
    },
  )
  it.each(['line', 'donut'] as const)(
    'renderiza gráfica %s sin inventar puntos',
    (type) => {
      render(
        <MemoryRouter>
          <AssistantResult
            response={{
              ...assistantResponse,
              visualization: {
                type,
                title: 'Serie verificada',
                points: [
                  { key: 'HIGH', label: 'Alta', value: 3 },
                  { key: 'LOW', label: 'Baja', value: 2 },
                ],
              },
            }}
          />
        </MemoryRouter>,
      )
      expect(screen.getByText('Serie verificada')).toBeInTheDocument()
      expect(screen.getByText('Alta: 3')).toBeInTheDocument()
      expect(screen.getByText('Baja: 2')).toBeInTheDocument()
    },
  )
  it('presenta ausencia de datos sin porcentaje inventado ni gráfica vacía', async () => {
    vi.mocked(assistantApi.query).mockResolvedValue({
      ...assistantResponse,
      answer: 'No se encontraron inspecciones.',
      metrics: [],
      visualization: null,
      warnings: ['Sin evidencia suficiente.'],
    })
    mount()
    await ask()
    expect(
      await screen.findByText('No se encontraron inspecciones.'),
    ).toBeInTheDocument()
    expect(screen.queryByText('83.33 %')).not.toBeInTheDocument()
    expect(screen.getByText('Sin evidencia suficiente.')).toBeInTheDocument()
  })
  it('aborta al desmontar y descarta respuestas de una conversación reiniciada', async () => {
    const deferredQuery = deferred<AssistantResponse>()
    vi.mocked(assistantApi.query).mockReturnValue(deferredQuery.promise)
    const user = userEvent.setup()
    const view = mount()
    await ask()
    const signal = vi.mocked(assistantApi.query).mock.calls[0][1]!
    await user.click(screen.getByRole('button', { name: 'Nueva conversación' }))
    expect(signal.aborted).toBe(true)
    await act(async () => deferredQuery.resolve(assistantResponse))
    expect(screen.queryByText(assistantResponse.answer)).not.toBeInTheDocument()
    vi.mocked(assistantApi.query).mockReturnValue(
      deferred<AssistantResponse>().promise,
    )
    await ask()
    const nextSignal = vi.mocked(assistantApi.query).mock.calls[1][1]!
    view.unmount()
    expect(nextSignal.aborted).toBe(true)
    const overviewSignal = vi.mocked(assistantApi.overview).mock.calls[0][0]!
    expect(overviewSignal.aborted).toBe(true)
  })
})
