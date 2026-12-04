import { StrictMode } from 'react'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { EvolutionChart } from './EvolutionChart'
import { inspectionsApi } from '../services/api'
import { stats } from '../test/fixtures'
import { quickEvolutionRange, utcRangeParams } from '../utils/evolution'
import type { InspectionStats } from '../types/inspection'

vi.mock('recharts', async (importOriginal) => {
  const original = await importOriginal<typeof import('recharts')>()
  const { cloneElement } = await import('react')
  return {
    ...original,
    ResponsiveContainer: ({ children }: { children: React.ReactElement }) =>
      cloneElement(children, { width: 500, height: 240 } as object),
  }
})

const generalStats = {
  data: stats,
  loading: false,
  error: null,
  retry: vi.fn(),
}
const today = '2026-12-04'

describe('selector y consultas de evolución', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(`${today}T10:00:00Z`))
    vi.spyOn(inspectionsApi, 'stats').mockImplementation(async (filters) => ({
      ...stats,
      dailyEvolution: [
        { date: filters?.from?.slice(0, 10) ?? today, totalInspections: 3 },
        ...(filters?.from?.slice(0, 10) !== filters?.to?.slice(0, 10)
          ? [{ date: filters?.to?.slice(0, 10) ?? today, totalInspections: 4 }]
          : []),
      ],
    }))
  })
  afterEach(() => vi.useRealTimers())

  it('empieza en 30 días y solo solicita estadísticas del intervalo', async () => {
    render(<EvolutionChart generalParams={{}} generalStats={generalStats} />)
    expect(screen.getByRole('combobox')).toHaveValue('30d')
    await waitFor(() =>
      expect(inspectionsApi.stats).toHaveBeenCalledExactlyOnceWith(
        utcRangeParams(quickEvolutionRange('30d')),
        expect.any(AbortSignal),
      ),
    )
    expect(await screen.findByText('7 inspecciones')).toBeInTheDocument()
    expect(screen.getByText(/Agrupación: Diaria/)).toBeInTheDocument()
  })
  it.each([
    ['1d', 'Diaria', 'bars'],
    ['7d', 'Diaria', 'area'],
    ['90d', 'Semanal', 'area'],
    ['1y', 'Mensual', 'area'],
  ] as const)(
    '%s muestra la agrupación y representación adecuadas',
    async (value, grouping, representation) => {
      const user = userEvent.setup()
      const view = render(
        <EvolutionChart generalParams={{}} generalStats={generalStats} />,
      )
      await screen.findByText('7 inspecciones')
      await user.selectOptions(screen.getByRole('combobox'), value)
      await waitFor(() =>
        expect(inspectionsApi.stats).toHaveBeenLastCalledWith(
          utcRangeParams(quickEvolutionRange(value)),
          expect.any(AbortSignal),
        ),
      )
      expect(
        await screen.findByText(new RegExp(`Agrupación: ${grouping}`)),
      ).toBeInTheDocument()
      expect(view.container.querySelector('.evolution-canvas')).toHaveAttribute(
        'data-representation',
        representation,
      )
      if (value === '1d') {
        const bars = view.container.querySelectorAll(
          '.recharts-bar-rectangle path',
        )
        expect(bars).toHaveLength(1)
        const width = Number(bars[0].getAttribute('width'))
        expect(width).toBeGreaterThan(0)
        expect(width).toBeLessThanOrEqual(56)
        expect(
          view.container.querySelector('.recharts-label-list'),
        ).toHaveTextContent('3')
      }
      expect(inspectionsApi.stats).toHaveBeenCalledTimes(2)
    },
  )
  it('permite un único día histórico, valida el intervalo y permite limpiarlo', async () => {
    const user = userEvent.setup()
    const view = render(
      <EvolutionChart generalParams={{}} generalStats={generalStats} />,
    )
    await screen.findByText('7 inspecciones')
    await user.selectOptions(screen.getByRole('combobox'), 'custom')
    await user.click(screen.getByRole('button', { name: 'Aplicar intervalo' }))
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Selecciona ambas fechas',
    )
    fireEvent.change(screen.getByLabelText('Evolución (UTC): desde'), {
      target: { value: '2020-05-01' },
    })
    fireEvent.change(screen.getByLabelText('Evolución (UTC): hasta'), {
      target: { value: '2020-05-01' },
    })
    await user.click(screen.getByRole('button', { name: 'Aplicar intervalo' }))
    await waitFor(() =>
      expect(inspectionsApi.stats).toHaveBeenLastCalledWith(
        { from: '2020-05-01T00:00:00.000Z', to: '2020-05-01T23:59:59.999Z' },
        expect.any(AbortSignal),
      ),
    )
    expect(await screen.findByText('3 inspecciones')).toBeInTheDocument()
    expect(view.container.querySelector('.evolution-canvas')).toHaveAttribute(
      'data-representation',
      'bars',
    )
    await user.click(screen.getByRole('button', { name: 'Aplicar intervalo' }))
    expect(inspectionsApi.stats).toHaveBeenCalledTimes(2)
    await user.click(screen.getByRole('button', { name: 'Limpiar intervalo' }))
    expect(screen.getByRole('combobox')).toHaveValue('30d')
    expect(
      screen.queryByLabelText('Evolución (UTC): desde'),
    ).not.toBeInTheDocument()
  })
  it('un filtro general reutiliza sus resultados sin otra consulta y bloquea períodos contradictorios', async () => {
    render(
      <EvolutionChart
        generalParams={{
          from: '2026-12-01T06:00:00Z',
          to: '2026-12-04T05:59:59.999Z',
        }}
        generalStats={generalStats}
      />,
    )
    expect(screen.getByRole('combobox')).toBeDisabled()
    expect(screen.getByRole('combobox')).toHaveValue('general')
    expect(
      screen.getByText(/Controlada por el filtro general/),
    ).toBeInTheDocument()
    expect(screen.getByText('12 inspecciones')).toBeInTheDocument()
    await act(async () => {})
    expect(inspectionsApi.stats).not.toHaveBeenCalled()
  })
  it('cancela la solicitud anterior e ignora su respuesta al cambiar rápido de período', async () => {
    const user = userEvent.setup()
    const pending: {
      signal?: AbortSignal
      resolve: (data: InspectionStats) => void
    }[] = []
    vi.mocked(inspectionsApi.stats).mockImplementation(
      (_filters, signal) =>
        new Promise((resolve) => pending.push({ signal, resolve })),
    )
    render(<EvolutionChart generalParams={{}} generalStats={generalStats} />)
    await waitFor(() => expect(pending).toHaveLength(1))
    await user.selectOptions(screen.getByRole('combobox'), '7d')
    await user.selectOptions(screen.getByRole('combobox'), '1d')
    expect(pending[0].signal?.aborted).toBe(true)
    expect(pending[1].signal?.aborted).toBe(true)
    await act(async () =>
      pending[2].resolve({
        ...stats,
        dailyEvolution: [{ date: today, totalInspections: 9 }],
      }),
    )
    expect(await screen.findByText('9 inspecciones')).toBeInTheDocument()
    await act(async () =>
      pending[0].resolve({
        ...stats,
        dailyEvolution: [{ date: today, totalInspections: 999 }],
      }),
    )
    expect(screen.getByText('9 inspecciones')).toBeInTheDocument()
    expect(screen.queryByText('999 inspecciones')).not.toBeInTheDocument()
  })
  it('presenta un estado vacío sin dibujar registros', async () => {
    vi.mocked(inspectionsApi.stats).mockResolvedValue({
      ...stats,
      dailyEvolution: [],
    })
    const view = render(
      <EvolutionChart generalParams={{}} generalStats={generalStats} />,
    )
    expect(
      await screen.findByText('Sin inspecciones en este período'),
    ).toBeInTheDocument()
    expect(screen.getByText('0 inspecciones')).toBeInTheDocument()
    expect(view.container.querySelector('[data-representation]')).toBeNull()
  })
  it('evita iniciar una segunda solicitud por el montaje de comprobación de StrictMode', async () => {
    render(
      <StrictMode>
        <EvolutionChart generalParams={{}} generalStats={generalStats} />
      </StrictMode>,
    )
    await screen.findByText('7 inspecciones')
    expect(inspectionsApi.stats).toHaveBeenCalledTimes(1)
  })
})
