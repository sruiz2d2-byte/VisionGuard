import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import { AnalysisProvider } from './AnalysisProvider'
import { InspectionImage } from './InspectionImage'
import { ThemeToggle } from './ThemeToggle'
import { AppLayout } from '../layouts/AppLayout'
import {
  applyTheme,
  currentTheme,
  storedTheme,
  THEME_STORAGE_KEY,
} from '../utils/theme'
import { InspectionResults } from './InspectionResults'
import { inspection } from '../test/fixtures'

describe('tema y navegación', () => {
  it('empieza en claro, cambia a oscuro, persiste y recupera la preferencia', async () => {
    const user = userEvent.setup()
    expect(storedTheme()).toBe('light')
    const view = render(<ThemeToggle />)
    await user.click(
      screen.getByRole('button', { name: 'Activar modo oscuro' }),
    )
    expect(currentTheme()).toBe('dark')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark')
    view.unmount()
    document.documentElement.dataset.theme = 'light'
    applyTheme(storedTheme()) // Misma inicialización usada al cargar la aplicación.
    render(<ThemeToggle />)
    expect(
      screen.getByRole('button', { name: 'Activar modo claro' }),
    ).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Activar modo claro' }))
    expect(currentTheme()).toBe('light')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light')
  })
  it('funciona cuando el navegador no permite usar localStorage', async () => {
    const user = userEvent.setup()
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('No disponible')
    })
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('No disponible')
    })
    expect(storedTheme()).toBe('light')
    render(<ThemeToggle />)
    await user.click(
      screen.getByRole('button', { name: 'Activar modo oscuro' }),
    )
    expect(
      screen.getByRole('button', { name: 'Activar modo claro' }),
    ).toBeInTheDocument()
  })
  it('conserva el tema al navegar, restablece el scroll y mantiene el menú funcional', async () => {
    const user = userEvent.setup()
    render(
      <MemoryRouter>
        <AnalysisProvider>
          <Routes>
            <Route element={<AppLayout />}>
              <Route index element={<h1>Inicio de prueba</h1>} />
              <Route path="historial" element={<h1>Historial de prueba</h1>} />
              <Route path="reportes" element={<h1>Reportes de prueba</h1>} />
            </Route>
          </Routes>
        </AnalysisProvider>
      </MemoryRouter>,
    )
    await user.click(
      screen.getByRole('button', { name: 'Activar modo oscuro' }),
    )
    vi.mocked(window.scrollTo).mockClear()
    await user.click(screen.getByRole('link', { name: 'Historial' }))
    expect(
      screen.getByRole('heading', { name: 'Historial de prueba' }),
    ).toBeInTheDocument()
    expect(window.scrollTo).toHaveBeenCalledWith({
      top: 0,
      left: 0,
      behavior: 'instant',
    })
    expect(currentTheme()).toBe('dark')
    const menu = screen.getByRole('button', { name: 'Abrir menú' })
    await user.click(menu)
    expect(menu).toHaveAttribute('aria-expanded', 'true')
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(menu).toHaveAttribute('aria-expanded', 'false')
    expect(menu).toHaveFocus()
    await user.click(screen.getByRole('link', { name: /Reportes/ }))
    expect(
      screen.getByRole('heading', { name: 'Reportes de prueba' }),
    ).toBeInTheDocument()
    expect(currentTheme()).toBe('dark')
  })
})

describe('fotografía ampliable', () => {
  it.each([false, true])(
    'abre desde una fotografía (miniatura=%s), bloquea el fondo y restaura foco y scroll',
    async (thumbnail) => {
      const user = userEvent.setup()
      document.body.style.overflow = 'auto'
      render(
        <InspectionImage
          id="id"
          available
          boxId="CAJA-1"
          thumbnail={thumbnail}
        />,
      )
      const trigger = screen.getByRole('button', {
        name: 'Ampliar fotografía del producto CAJA-1',
      })
      await user.click(trigger)
      const dialog = screen.getByRole('dialog', {
        name: 'Fotografía original · CAJA-1',
      })
      expect(within(dialog).getByRole('img')).toHaveAttribute(
        'src',
        '/api/inspections/id/image',
      )
      expect(document.body.style.overflow).toBe('hidden')
      const close = screen.getByRole('button', {
        name: 'Cerrar fotografía ampliada',
      })
      expect(close).toHaveFocus()
      await user.tab()
      expect(close).toHaveFocus()
      await user.tab({ shift: true })
      expect(close).toHaveFocus()
      await user.click(close)
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      expect(trigger).toHaveFocus()
      expect(document.body.style.overflow).toBe('auto')
      document.body.style.overflow = ''
    },
  )
  it('cierra con Escape y con clic fuera de la foto; la foto no cierra el modal', async () => {
    const user = userEvent.setup()
    render(<InspectionImage id="id" available boxId="CAJA-1" />)
    const trigger = screen.getByRole('button', { name: /Ampliar fotografía/ })
    await user.click(trigger)
    await user.click(within(screen.getByRole('dialog')).getByRole('img'))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(trigger).toHaveFocus()
    await user.click(trigger)
    fireEvent.click(screen.getByRole('dialog').parentElement!)
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(trigger).toHaveFocus()
  })
  it('no ofrece ampliar registros antiguos sin foto ni imágenes que fallaron', () => {
    const view = render(
      <InspectionImage id="old" available={false} boxId="ANTIGUA" />,
    )
    expect(screen.getByText('Sin fotografía asociada')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Ampliar/ })).toBeNull()
    view.rerender(
      <InspectionImage key="available" id="id" available boxId="CAJA-1" />,
    )
    fireEvent.error(screen.getByRole('img'))
    expect(
      screen.getByText('No se pudo cargar la fotografía'),
    ).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Ampliar/ })).toBeNull()
  })
  it('maneja errores al cargar la original ampliada y mantiene el cierre disponible', async () => {
    const user = userEvent.setup()
    render(<InspectionImage id="id" available boxId="CAJA-1" />)
    await user.click(screen.getByRole('button', { name: /Ampliar fotografía/ }))
    fireEvent.error(within(screen.getByRole('dialog')).getByRole('img'))
    expect(screen.getByText('Fotografía no disponible')).toBeInTheDocument()
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
  })
  it('presenta el resultado sin defectos de forma compacta y conserva el aviso de IA', () => {
    render(
      <InspectionResults
        inspection={{
          ...inspection,
          defects: [],
          preliminaryStatus: 'NO_VISIBLE_DEFECTS',
          estimatedSeverity: 'NONE',
        }}
      />,
    )
    expect(
      screen.getByText('No se registraron defectos').closest('.empty-state'),
    ).toHaveClass('compact')
    expect(
      screen.getByText(/no sustituyen una revisión humana/),
    ).toBeInTheDocument()
    expect(screen.getByText('Sin defectos visibles')).toBeInTheDocument()
    expect(screen.getByText(inspection.description)).toBeInTheDocument()
  })
})
