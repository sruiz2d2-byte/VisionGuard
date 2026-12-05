import { act, fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { SettingsPage } from './SettingsPage'
import { alertSettingsApi } from '../services/api'
import { responseDurations, validateAlertSettings } from '../utils/decisions'
import App from '../App'

describe('configuración de alertas', () => {
  it('la ruta real /configuracion aparece en el menú y permite abrir la pantalla', async () => {
    vi.spyOn(alertSettingsApi, 'get').mockResolvedValue({
      recipient: 'saved@example.com',
      responseTimeoutSeconds: 60,
    })
    window.history.replaceState({}, '', '/configuracion')
    const view = render(<App />)
    expect(
      await screen.findByRole('heading', { name: 'Configuración de alertas' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Configuración' })).toHaveAttribute(
      'href',
      '/configuracion',
    )
    view.unmount()
    window.history.replaceState({}, '', '/')
  })
  it('carga la configuración del servidor y presenta los seis plazos', async () => {
    vi.spyOn(alertSettingsApi, 'get').mockResolvedValue({
      recipient: 'saved@example.com',
      responseTimeoutSeconds: 300,
    })
    render(<SettingsPage />)
    expect(screen.getByText('Cargando configuración…')).toBeInTheDocument()
    expect(await screen.findByLabelText('Correo destinatario')).toHaveValue(
      'saved@example.com',
    )
    expect(screen.getByLabelText('Tiempo máximo de respuesta')).toHaveValue(
      '300',
    )
    expect(screen.getAllByRole('option')).toHaveLength(6)
    responseDurations.forEach((option) =>
      expect(screen.getByRole('option', { name: option.label })).toHaveValue(
        String(option.seconds),
      ),
    )
    expect(
      screen.getByText(
        'Los cambios se aplicarán únicamente a nuevas inspecciones.',
      ),
    ).toBeInTheDocument()
    expect(screen.getByText(/se rechazará automáticamente/)).toBeInTheDocument()
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
  })

  it('guarda con bloqueo de duplicados y solo confirma después de la respuesta', async () => {
    const user = userEvent.setup()
    vi.spyOn(alertSettingsApi, 'get').mockResolvedValue({
      recipient: 'old@example.com',
      responseTimeoutSeconds: 60,
    })
    let resolve!: (settings: {
      recipient: string
      responseTimeoutSeconds: number
    }) => void
    const update = vi.spyOn(alertSettingsApi, 'update').mockImplementation(
      () =>
        new Promise((done) => {
          resolve = done
        }),
    )
    render(<SettingsPage />)
    const email = await screen.findByLabelText('Correo destinatario')
    await user.clear(email)
    await user.type(email, 'new@example.com')
    await user.selectOptions(
      screen.getByLabelText('Tiempo máximo de respuesta'),
      '259200',
    )
    await user.dblClick(screen.getByRole('button', { name: 'Guardar cambios' }))
    expect(update).toHaveBeenCalledTimes(1)
    expect(update.mock.calls[0][0]).toEqual({
      recipient: 'new@example.com',
      responseTimeoutSeconds: 259200,
    })
    expect(screen.getByRole('button', { name: /Guardando/ })).toBeDisabled()
    expect(
      screen.queryByText('Configuración guardada correctamente.'),
    ).not.toBeInTheDocument()
    await act(async () =>
      resolve({ recipient: 'new@example.com', responseTimeoutSeconds: 259200 }),
    )
    expect(
      screen.getByText('Configuración guardada correctamente.'),
    ).toBeInTheDocument()
    expect(localStorage.length).toBe(0)
  })

  it.each([
    '',
    'invalid',
    'one@example.com,two@example.com',
    'Name <one@example.com>',
  ])('valida el correo sin enviar solicitudes: %s', async (recipient) => {
    vi.spyOn(alertSettingsApi, 'get').mockResolvedValue({
      recipient,
      responseTimeoutSeconds: 60,
    })
    const update = vi.spyOn(alertSettingsApi, 'update')
    render(<SettingsPage />)
    await screen.findByLabelText('Correo destinatario')
    fireEvent.click(screen.getByRole('button', { name: 'Guardar cambios' }))
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Introduce un único correo destinatario válido.',
    )
    expect(update).not.toHaveBeenCalled()
  })

  it('rechaza plazos no permitidos y presenta fallos de carga y guardado', async () => {
    expect(
      validateAlertSettings({
        recipient: 'valid@example.com',
        responseTimeoutSeconds: 61,
      }),
    ).toContain('seis plazos')
    const load = vi
      .spyOn(alertSettingsApi, 'get')
      .mockRejectedValueOnce(new Error('Error de carga'))
      .mockResolvedValue({
        recipient: 'valid@example.com',
        responseTimeoutSeconds: 60,
      })
    vi.spyOn(alertSettingsApi, 'update').mockRejectedValue(
      new Error('No se pudo confirmar el guardado.'),
    )
    render(<SettingsPage />)
    await screen.findByText('Error de carga')
    await userEvent
      .setup()
      .click(screen.getByRole('button', { name: 'Reintentar' }))
    await screen.findByLabelText('Correo destinatario')
    await userEvent
      .setup()
      .click(screen.getByRole('button', { name: 'Guardar cambios' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'No se pudo confirmar el guardado.',
    )
    expect(load).toHaveBeenCalledTimes(2)
    expect(
      screen.queryByText('Configuración guardada correctamente.'),
    ).not.toBeInTheDocument()
  })
})
