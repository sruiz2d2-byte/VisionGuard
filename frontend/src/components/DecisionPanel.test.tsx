import { act, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { DecisionPanel } from './DecisionPanel'
import { DecisionBadge } from './DecisionBadge'
import {
  DecisionConflictError,
  decisionsApi,
  inspectionsApi,
} from '../services/api'
import { inspection } from '../test/fixtures'
import { decisionFixture, serverTime } from '../test/decisionFixtures'
import type { DecisionLookup, DecisionStatus } from '../types/decision'
import { formatRemaining } from '../utils/decisions'

const flush = async (milliseconds = 0) => {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(milliseconds)
  })
}
const mount = () => render(<DecisionPanel id={inspection.inspectionId} />)

beforeEach(() => {
  vi.useFakeTimers({
    toFake: [
      'setTimeout',
      'clearTimeout',
      'setInterval',
      'clearInterval',
      'performance',
    ],
  })
  vi.spyOn(inspectionsApi, 'notification').mockResolvedValue({
    status: 'SENT',
    sentAt: serverTime,
  })
  vi.spyOn(window, 'confirm').mockReturnValue(true)
})
afterEach(() => vi.useRealTimers())

describe('decisión de calidad', () => {
  it.each([
    ['WAITING_NOTIFICATION', 'Esperando notificación'],
    ['ACCEPTED', 'Aceptada'],
    ['REJECTED', 'Rechazada'],
    ['AUTO_REJECTED', 'Rechazada automáticamente'],
  ] as const)('presenta %s sin contador ni botones', async (status, label) => {
    vi.spyOn(decisionsApi, 'get').mockResolvedValue(decisionFixture(status))
    mount()
    await flush()
    expect(screen.getByRole('heading', { name: label })).toBeInTheDocument()
    expect(screen.queryByRole('timer')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: 'Aceptar' }),
    ).not.toBeInTheDocument()
    if (status === 'WAITING_NOTIFICATION')
      expect(
        screen.getByText(/El plazo todavía no ha comenzado/),
      ).toBeInTheDocument()
    if (status === 'AUTO_REJECTED')
      expect(screen.getByText(/Fecha límite original/)).toBeInTheDocument()
  })

  it.each(['NOT_REQUIRED', 'NOT_REGISTERED'] as const)(
    'presenta availability %s sin atribuir una decisión',
    async (availability) => {
      vi.spyOn(decisionsApi, 'get').mockResolvedValue({
        availability,
        decision: null,
        serverNow: serverTime,
      })
      mount()
      await flush()
      expect(
        screen.getByText(
          availability === 'NOT_REQUIRED'
            ? 'No requiere decisión'
            : 'Sin ciclo de decisión registrado',
        ),
      ).toBeInTheDocument()
      expect(screen.queryByRole('timer')).not.toBeInTheDocument()
      expect(
        screen.queryByRole('button', { name: 'Aceptar' }),
      ).not.toBeInTheDocument()
    },
  )

  it('usa serverNow y un reloj monotónico aunque cambie la hora local', async () => {
    vi.spyOn(decisionsApi, 'get').mockResolvedValue(decisionFixture())
    vi.spyOn(Date, 'now').mockReturnValue(Date.parse('2040-01-01T00:00:00Z'))
    mount()
    await flush()
    expect(screen.getByRole('timer')).toHaveTextContent('01:00')
    expect(screen.getByRole('progressbar')).toHaveAttribute('value', '60000')
    await flush(1000)
    expect(screen.getByRole('timer')).toHaveTextContent('00:59')
    vi.mocked(Date.now).mockReturnValue(0)
    await flush(1000)
    expect(screen.getByRole('timer')).toHaveTextContent('00:58')
    expect(screen.getByRole('button', { name: 'Aceptar' })).toBeEnabled()
  })

  it('formatea minutos, horas y días', () => {
    expect(formatRemaining(0)).toBe('00:00')
    expect(formatRemaining(300000)).toBe('05:00')
    expect(formatRemaining(3600000)).toBe('01:00:00')
    expect(formatRemaining(86400000)).toBe('1 día 00:00:00')
    expect(formatRemaining(259200000)).toBe('3 días 00:00:00')
  })

  it.each(['FAILED', 'UNCERTAIN'] as const)(
    'un correo %s no inicia contador ni permite decidir',
    async (status) => {
      vi.spyOn(inspectionsApi, 'notification').mockResolvedValue({
        status,
        sentAt: null,
      })
      vi.spyOn(decisionsApi, 'get').mockResolvedValue(
        decisionFixture('WAITING_NOTIFICATION'),
      )
      mount()
      await flush()
      expect(
        screen.getByText(
          status === 'FAILED' ? 'Error de envío' : 'Envío incierto',
        ),
      ).toBeInTheDocument()
      expect(
        screen.getByText(/El plazo todavía no ha comenzado/),
      ).toBeInTheDocument()
      expect(screen.queryByRole('timer')).not.toBeInTheDocument()
      expect(
        screen.queryByRole('button', { name: 'Aceptar' }),
      ).not.toBeInTheDocument()
    },
  )

  it('recargar consulta el límite persistido y no reinicia el plazo', async () => {
    const get = vi
      .spyOn(decisionsApi, 'get')
      .mockResolvedValueOnce(decisionFixture())
      .mockResolvedValue({
        ...decisionFixture(),
        serverNow: new Date(Date.parse(serverTime) + 30000).toISOString(),
      })
    const view = mount()
    await flush()
    expect(screen.getByRole('timer')).toHaveTextContent('01:00')
    view.unmount()
    mount()
    await flush()
    expect(get).toHaveBeenCalledTimes(2)
    expect(screen.getByRole('timer')).toHaveTextContent('00:30')
    expect(localStorage.length).toBe(0)
  })

  it('sincroniza cada cinco segundos y al recuperar foco/visibilidad sin superponer GET', async () => {
    const get = vi
      .spyOn(decisionsApi, 'get')
      .mockResolvedValue(decisionFixture())
    mount()
    await flush()
    await flush(5000)
    expect(get).toHaveBeenCalledTimes(2)
    let resolve!: (value: DecisionLookup) => void
    get.mockImplementationOnce(
      () =>
        new Promise((done) => {
          resolve = done
        }),
    )
    fireEvent(window, new Event('focus'))
    fireEvent(document, new Event('visibilitychange'))
    await flush(5000)
    expect(get).toHaveBeenCalledTimes(3)
    await act(async () =>
      resolve({
        ...decisionFixture(),
        serverNow: new Date(Date.parse(serverTime) + 10000).toISOString(),
      }),
    )
    fireEvent(document, new Event('visibilitychange'))
    await flush()
    expect(get).toHaveBeenCalledTimes(4)
  })

  it('al llegar a cero bloquea ambas acciones y solo muestra rechazo cuando lo confirma el servidor', async () => {
    const get = vi
      .spyOn(decisionsApi, 'get')
      .mockResolvedValueOnce(decisionFixture('PENDING', 2))
      .mockResolvedValueOnce({
        ...decisionFixture('PENDING', 0),
        serverNow: new Date(Date.parse(serverTime) + 2000).toISOString(),
      })
      .mockResolvedValue({
        ...decisionFixture('AUTO_REJECTED', 0),
        serverNow: new Date(Date.parse(serverTime) + 6000).toISOString(),
      })
    mount()
    await flush(2000)
    expect(screen.getByRole('timer')).toHaveTextContent('00:00')
    expect(screen.getByRole('button', { name: 'Aceptar' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Rechazar' })).toBeDisabled()
    expect(screen.getByText(/Comprobando vencimiento/)).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: 'Rechazada automáticamente' }),
    ).not.toBeInTheDocument()
    await flush(5000)
    expect(
      screen.getByRole('heading', { name: 'Rechazada automáticamente' }),
    ).toBeInTheDocument()
    const calls = get.mock.calls.length
    await flush(20000)
    fireEvent(window, new Event('focus'))
    await flush()
    expect(get).toHaveBeenCalledTimes(calls)
    expect(screen.queryByRole('timer')).not.toBeInTheDocument()
  })

  it.each(['ACCEPTED', 'REJECTED'] as const)(
    'confirma y envía %s una sola vez sin actualización optimista',
    async (status) => {
      vi.spyOn(decisionsApi, 'get').mockResolvedValue(decisionFixture())
      let resolve!: (value: DecisionLookup) => void
      const post = vi.spyOn(decisionsApi, 'decide').mockImplementation(
        () =>
          new Promise((done) => {
            resolve = done
          }),
      )
      mount()
      await flush()
      const button = screen.getByRole('button', {
        name: status === 'ACCEPTED' ? 'Aceptar' : 'Rechazar',
      })
      fireEvent.click(button)
      fireEvent.click(button)
      expect(window.confirm).toHaveBeenCalledExactlyOnceWith(
        'Esta decisión es definitiva. ¿Deseas continuar?',
      )
      expect(post).toHaveBeenCalledTimes(1)
      expect(post.mock.calls[0][1]).toBe(status)
      expect(
        screen.getByRole('heading', { name: 'Pendiente de decisión' }),
      ).toBeInTheDocument()
      expect(screen.getByRole('button', { name: 'Aceptar' })).toBeDisabled()
      expect(screen.getByRole('button', { name: 'Rechazar' })).toBeDisabled()
      await act(async () => resolve(decisionFixture(status)))
      expect(
        screen.getByRole('heading', {
          name: status === 'ACCEPTED' ? 'Aceptada' : 'Rechazada',
        }),
      ).toBeInTheDocument()
      expect(screen.queryByRole('timer')).not.toBeInTheDocument()
    },
  )

  it('cancelar la confirmación no envía decisiones', async () => {
    vi.spyOn(decisionsApi, 'get').mockResolvedValue(decisionFixture())
    const post = vi.spyOn(decisionsApi, 'decide')
    vi.mocked(window.confirm).mockReturnValue(false)
    mount()
    await flush()
    fireEvent.click(screen.getByRole('button', { name: 'Aceptar' }))
    expect(post).not.toHaveBeenCalled()
  })

  it('aplica current de HTTP 409 y muestra el conflicto', async () => {
    vi.spyOn(decisionsApi, 'get').mockResolvedValue(decisionFixture())
    vi.spyOn(decisionsApi, 'decide').mockRejectedValue(
      new DecisionConflictError('Conflicto', decisionFixture('AUTO_REJECTED')),
    )
    mount()
    await flush()
    fireEvent.click(screen.getByRole('button', { name: 'Aceptar' }))
    await flush()
    expect(
      screen.getByRole('heading', { name: 'Rechazada automáticamente' }),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/La decisión ya no está disponible o venció el plazo/),
    ).toBeInTheDocument()
  })

  it('reconcilia un fallo de red antes de permitir reintentos y conserva el bloqueo si también falla GET', async () => {
    const get = vi
      .spyOn(decisionsApi, 'get')
      .mockResolvedValueOnce(decisionFixture())
      .mockRejectedValue(new Error('Sin conexión'))
    const post = vi
      .spyOn(decisionsApi, 'decide')
      .mockRejectedValue(new Error('Resultado desconocido'))
    mount()
    await flush()
    fireEvent.click(screen.getByRole('button', { name: 'Aceptar' }))
    await flush()
    expect(get).toHaveBeenCalledTimes(2)
    expect(screen.getByRole('button', { name: 'Aceptar' })).toBeDisabled()
    expect(screen.getByRole('alert')).toHaveTextContent('Sin conexión')
    fireEvent.click(screen.getByRole('button', { name: 'Aceptar' }))
    expect(post).toHaveBeenCalledTimes(1)
    get.mockResolvedValue(decisionFixture('ACCEPTED'))
    fireEvent.click(screen.getByRole('button', { name: 'Actualizar decisión' }))
    await flush()
    expect(
      screen.getByRole('heading', { name: 'Aceptada' }),
    ).toBeInTheDocument()
  })

  it('descarta respuestas con serverNow anterior', async () => {
    const get = vi
      .spyOn(decisionsApi, 'get')
      .mockResolvedValueOnce(decisionFixture())
    const old = decisionFixture('ACCEPTED')
    old.serverNow = '2026-12-04T17:00:00Z'
    get.mockResolvedValue(old)
    mount()
    await flush()
    await flush(5000)
    expect(
      screen.getByRole('heading', { name: 'Pendiente de decisión' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('heading', { name: 'Aceptada' }),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Se descartó una respuesta anterior',
    )
  })

  it('cancela solicitudes y eventos al desmontar; ignora respuestas tardías de otro UUID', async () => {
    let resolve!: (value: DecisionLookup) => void
    const get = vi
      .spyOn(decisionsApi, 'get')
      .mockImplementationOnce(
        () =>
          new Promise((done) => {
            resolve = done
          }),
      )
      .mockResolvedValue({
        availability: 'NOT_REGISTERED',
        decision: null,
        serverNow: serverTime,
      })
    const view = mount()
    await flush()
    const signal = get.mock.calls[0][1]
    view.rerender(<DecisionPanel id="00000000-0000-4000-8000-000000000099" />)
    await flush()
    expect(signal?.aborted).toBe(true)
    await act(async () => resolve(decisionFixture('ACCEPTED')))
    expect(
      screen.getByText('Sin ciclo de decisión registrado'),
    ).toBeInTheDocument()
    const calls = get.mock.calls.length
    view.unmount()
    fireEvent(window, new Event('focus'))
    fireEvent(document, new Event('visibilitychange'))
    await flush(30000)
    expect(get).toHaveBeenCalledTimes(calls)
    expect(vi.getTimerCount()).toBe(0)
  })

  it.each(['light', 'dark'])('conserva ambos temas: %s', async (theme) => {
    document.documentElement.dataset.theme = theme
    vi.spyOn(decisionsApi, 'get').mockResolvedValue(decisionFixture('ACCEPTED'))
    mount()
    await flush()
    expect(screen.getByLabelText('Decisión de calidad')).toHaveClass(
      'panel',
      'decision-ACCEPTED',
    )
    expect(document.documentElement.dataset.theme).toBe(theme)
  })

  it.each([
    'ACCEPTED',
    'REJECTED',
    'AUTO_REJECTED',
    'WAITING_NOTIFICATION',
    'PENDING',
  ] as DecisionStatus[])(
    'el indicador del historial presenta %s sin solicitar datos',
    (status) => {
      render(<DecisionBadge availability="REGISTERED" status={status} />)
      expect(
        screen.getByText(
          status === 'PENDING'
            ? 'Pendiente'
            : (
                {
                  ACCEPTED: 'Aceptada',
                  REJECTED: 'Rechazada',
                  AUTO_REJECTED: 'Rechazada automáticamente',
                  WAITING_NOTIFICATION: 'Esperando notificación',
                } as Record<string, string>
              )[status],
        ),
      ).toBeInTheDocument()
      expect(fetch).not.toHaveBeenCalled()
    },
  )
})
