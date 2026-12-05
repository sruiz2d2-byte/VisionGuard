import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { NotificationStatus } from './NotificationStatus'
import { DetailPage } from '../pages/DetailPage'
import { inspectionsApi } from '../services/api'
import { inspection, jsonResponse } from '../test/fixtures'
import type { InspectionNotification } from '../types/inspection'

afterEach(() => vi.useRealTimers())

describe('notificaciones de inspección', () => {
  it('consulta el endpoint sin generar un nuevo análisis ni correo', async () => {
    const status: InspectionNotification = { status: 'PENDING', sentAt: null }
    vi.mocked(fetch).mockResolvedValue(jsonResponse(status))
    expect(await inspectionsApi.notification(inspection.inspectionId)).toEqual(
      status,
    )
    expect(fetch).toHaveBeenCalledExactlyOnceWith(
      `/api/inspections/${inspection.inspectionId}/notification`,
      { headers: { Accept: 'application/json' }, signal: undefined },
    )
  })

  it.each([
    ['PENDING', 'Pendiente'],
    ['SENDING', 'Enviando'],
    ['SENT', 'Correo enviado'],
    ['FAILED', 'Error de envío'],
    ['UNCERTAIN', 'Envío incierto'],
    ['NONE', 'Sin notificación'],
  ] as const)(
    'muestra %s y conserva los estilos del tema oscuro',
    async (status, label) => {
      document.documentElement.dataset.theme = 'dark'
      vi.spyOn(inspectionsApi, 'notification').mockResolvedValue({
        status,
        sentAt: null,
      })
      render(<NotificationStatus id={inspection.inspectionId} />)
      expect(await screen.findByText(label)).toBeInTheDocument()
      expect(screen.getByLabelText('Notificación por correo')).toHaveClass(
        'panel',
      )
      expect(document.documentElement.dataset.theme).toBe('dark')
      if (status === 'SENT')
        expect(
          screen.getByText(/no confirma recepción ni lectura/),
        ).toBeInTheDocument()
      if (status === 'UNCERTAIN')
        expect(screen.getByText(/Requiere revisión/)).toBeInTheDocument()
    },
  )

  it('muestra la fecha de aceptación SMTP y permite actualizar el estado', async () => {
    const user = userEvent.setup()
    const sentAt = '2026-12-04T18:00:00Z'
    const notification = vi
      .spyOn(inspectionsApi, 'notification')
      .mockResolvedValueOnce({ status: 'PENDING', sentAt: null })
      .mockResolvedValue({ status: 'SENT', sentAt })
    render(<NotificationStatus id={inspection.inspectionId} />)
    await screen.findByText('Pendiente')
    await user.click(screen.getByRole('button', { name: 'Actualizar estado' }))
    await screen.findByText('Correo enviado')
    expect(
      screen
        .getByText(/no confirma recepción ni lectura/)
        .querySelector('time'),
    ).toHaveAttribute('datetime', sentAt)
    expect(notification).toHaveBeenCalledTimes(2)
  })

  it('actualiza los pendientes y deja de consultar después de SENT', async () => {
    vi.useFakeTimers()
    const notification = vi
      .spyOn(inspectionsApi, 'notification')
      .mockResolvedValueOnce({ status: 'PENDING', sentAt: null })
      .mockResolvedValue({ status: 'SENT', sentAt: '2026-12-04T18:00:00Z' })
    const view = render(<NotificationStatus id={inspection.inspectionId} />)
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0)
    })
    expect(screen.getByText('Pendiente')).toBeInTheDocument()
    await act(async () => {
      await vi.advanceTimersByTimeAsync(10000)
    })
    expect(screen.getByText('Correo enviado')).toBeInTheDocument()
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30000)
    })
    expect(notification).toHaveBeenCalledTimes(2)
    view.unmount()
  })

  it('conserva el detalle si falla la consulta de notificación y permite reintentar', async () => {
    vi.spyOn(inspectionsApi, 'detail').mockResolvedValue(inspection)
    vi.spyOn(inspectionsApi, 'notification')
      .mockRejectedValueOnce(new Error('fallo'))
      .mockResolvedValue({ status: 'NONE', sentAt: null })
    render(
      <MemoryRouter
        initialEntries={[`/inspecciones/${inspection.inspectionId}`]}
      >
        <Routes>
          <Route path="/inspecciones/:id" element={<DetailPage />} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByText('No se pudo consultar la notificación.')
    expect(screen.getByText(inspection.inspectionId)).toBeInTheDocument()
    await userEvent
      .setup()
      .click(screen.getByRole('button', { name: 'Actualizar estado' }))
    await screen.findByText('Sin notificación')
    expect(inspectionsApi.detail).toHaveBeenCalledTimes(1)
  })

  it('cancela consultas al desmontar el componente', async () => {
    const notification = vi
      .spyOn(inspectionsApi, 'notification')
      .mockImplementation(() => new Promise(() => {}))
    const view = render(<NotificationStatus id={inspection.inspectionId} />)
    await waitFor(() => expect(notification).toHaveBeenCalledTimes(1))
    const signal = notification.mock.calls[0][1]
    view.unmount()
    expect(signal?.aborted).toBe(true)
  })
})
