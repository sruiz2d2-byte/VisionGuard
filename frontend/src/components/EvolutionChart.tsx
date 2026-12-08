import { useCallback, useMemo, useState } from 'react'
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  LabelList,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { useApiQuery } from '../hooks/useApiQuery'
import { inspectionsApi } from '../services/api'
import type {
  DateFilters,
  InspectionStats,
  ProductType,
} from '../types/inspection'
import { formatNumber } from '../utils/format'
import {
  aggregateEvolution,
  evolutionPresets,
  formatUtcRange,
  generalEvolutionRange,
  quickEvolutionRange,
  utcRangeParams,
  validUtcRange,
} from '../utils/evolution'
import type { EvolutionPreset, UtcRange } from '../utils/evolution'
import { DateFields } from './DateFields'
import { EmptyState, ErrorState, Loading } from './Feedback'

interface Props {
  generalParams: { from?: string; to?: string; productType?: ProductType | '' }
  generalStats: {
    data: InspectionStats | null
    loading: boolean
    error: string | null
    retry: () => void
  }
}

export function EvolutionChart({ generalParams, generalStats }: Props) {
  const [preset, setPreset] = useState<EvolutionPreset>('30d')
  const [range, setRange] = useState(() => quickEvolutionRange('30d'))
  const [draft, setDraft] = useState<DateFilters>({ from: '', to: '' })
  const [error, setError] = useState<string | null>(null)
  const controlled = Boolean(generalParams.from || generalParams.to)
  const load = useCallback(
    (signal: AbortSignal) =>
      inspectionsApi.stats(
        { ...utcRangeParams(range), productType: generalParams.productType },
        signal,
      ),
    [range, generalParams.productType],
  )
  const query = useApiQuery(controlled ? null : load)
  const source = controlled ? generalStats : query
  const activeRange = useMemo(
    () =>
      controlled
        ? generalEvolutionRange(
            generalParams,
            source.data?.dailyEvolution ?? [],
          )
        : range,
    [controlled, generalParams, source.data, range],
  )
  const series = useMemo(
    () =>
      source.data
        ? aggregateEvolution(source.data.dailyEvolution, activeRange)
        : null,
    [source.data, activeRange],
  )

  function applyRange(next: UtcRange) {
    if (next.from !== range.from || next.to !== range.to) setRange(next)
  }
  const axes = (
    <>
      <CartesianGrid
        strokeDasharray="4 4"
        vertical={false}
        stroke="var(--chart-grid)"
      />
      <XAxis
        dataKey="label"
        tickLine={false}
        axisLine={false}
        tick={{ fill: 'var(--text-muted)', fontSize: 12 }}
        minTickGap={38}
        interval="preserveStartEnd"
      />
      <YAxis
        width={58}
        allowDecimals={false}
        domain={[0, 'auto']}
        tickLine={false}
        axisLine={false}
        tick={{ fill: 'var(--text-muted)', fontSize: 12 }}
      />
      <Tooltip
        content={({ active, payload }) => {
          const point = payload?.[0]?.payload
          return active && point ? (
            <div className="chart-tooltip">
              <strong>{String(point.interval)} · UTC</strong>
              <p>{formatNumber(Number(point.total))} inspecciones</p>
            </div>
          ) : null
        }}
        cursor={{ stroke: 'var(--border)', fill: 'var(--surface-subtle)' }}
      />
    </>
  )
  return (
    <section className="panel daily-panel" aria-labelledby="evolution-title">
      <div className="panel-heading evolution-heading">
        <div>
          <h2 id="evolution-title">Evolución de inspecciones</h2>
          <p>Volumen de inspecciones · Agrupación UTC</p>
        </div>
        <label className="field evolution-select">
          <span>Período de evolución</span>
          <select
            value={controlled ? 'general' : preset}
            disabled={controlled}
            aria-describedby="evolution-scope"
            onChange={(event) => {
              const value = event.target.value as EvolutionPreset
              setPreset(value)
              setError(null)
              if (value !== 'custom') applyRange(quickEvolutionRange(value))
            }}
          >
            {controlled && (
              <option value="general">Filtro general del dashboard</option>
            )}
            {evolutionPresets.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </label>
      </div>
      {!controlled && preset === 'custom' && (
        <form
          className="evolution-custom"
          onSubmit={(event) => {
            event.preventDefault()
            if (!validUtcRange(draft)) {
              setError(
                'Selecciona ambas fechas; la inicial no debe ser posterior a la final.',
              )
              return
            }
            setError(null)
            applyRange({ ...draft })
          }}
        >
          <DateFields
            value={draft}
            onChange={setDraft}
            labelPrefix="Evolución (UTC)"
          />
          <button className="button secondary" type="submit">
            Aplicar intervalo
          </button>
          <button
            className="button ghost"
            type="button"
            onClick={() => {
              setDraft({ from: '', to: '' })
              setError(null)
              setPreset('30d')
              applyRange(quickEvolutionRange('30d'))
            }}
          >
            Limpiar intervalo
          </button>
          {error && (
            <p className="field-error" role="alert">
              {error}
            </p>
          )}
        </form>
      )}
      <div className="evolution-summary">
        <p>
          <strong>Período activo:</strong> {formatUtcRange(activeRange)} · UTC
        </p>
        <span>
          {series
            ? `${formatNumber(series.total)} inspecciones`
            : 'Consultando…'}
        </span>
      </div>
      <p id="evolution-scope" className="evolution-scope">
        {controlled
          ? 'Controlada por el filtro general. Sus límites se mantienen en hora local; las agrupaciones se muestran en UTC. Limpia el filtro general para elegir otro período aquí.'
          : 'Este selector afecta únicamente a esta gráfica. Los períodos rápidos terminan hoy en UTC.'}
      </p>
      {source.loading ? (
        <div className="evolution-canvas">
          <Loading>Cargando evolución…</Loading>
        </div>
      ) : source.error ? (
        <ErrorState message={source.error} retry={source.retry} />
      ) : (
        series && (
          <>
            <p className="grouping-label">
              Agrupación: {series.grouping} · {series.points.length} períodos
            </p>
            {series.total === 0 ? (
              <div className="evolution-canvas evolution-empty">
                <EmptyState compact title="Sin inspecciones en este período">
                  Selecciona otro intervalo para consultar la actividad.
                </EmptyState>
              </div>
            ) : (
              <div
                className="chart-area evolution-canvas"
                data-representation={series.bars ? 'bars' : 'area'}
                aria-hidden="true"
              >
                <ResponsiveContainer width="100%" height="100%" minWidth={0}>
                  {series.bars ? (
                    <BarChart
                      data={series.points}
                      margin={{ top: 24, right: 20, bottom: 0, left: 0 }}
                      barCategoryGap="35%"
                    >
                      {axes}
                      <Bar
                        dataKey="total"
                        name="Inspecciones"
                        fill="var(--primary)"
                        maxBarSize={56}
                        radius={[4, 4, 0, 0]}
                        isAnimationActive={false}
                      >
                        <LabelList
                          dataKey="total"
                          position="top"
                          fill="var(--text)"
                          formatter={(value) =>
                            typeof value === 'number' && value > 0
                              ? formatNumber(value)
                              : ''
                          }
                        />
                      </Bar>
                    </BarChart>
                  ) : (
                    <AreaChart
                      data={series.points}
                      margin={{ top: 16, right: 20, bottom: 0, left: 0 }}
                    >
                      {axes}
                      <Area
                        type="linear"
                        dataKey="total"
                        name="Inspecciones"
                        stroke="var(--primary)"
                        strokeWidth={2}
                        fill="var(--chart-fill)"
                        dot={false}
                        activeDot={{ r: 4 }}
                        isAnimationActive={false}
                      />
                    </AreaChart>
                  )}
                </ResponsiveContainer>
              </div>
            )}
            <details className="chart-data">
              <summary>Ver datos de la gráfica</summary>
              <ul>
                {series.points.map((point) => (
                  <li key={point.start}>
                    {point.interval}: {formatNumber(point.total)} inspecciones
                  </li>
                ))}
              </ul>
            </details>
          </>
        )
      )}
      <p className="chart-footnote">
        Los días se agrupan en UTC. Semanas desde el lunes y meses naturales.
        Los extremos parciales solo incluyen las inspecciones del intervalo
        consultado.
      </p>
    </section>
  )
}
