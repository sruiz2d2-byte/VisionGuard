import { useCallback, useState } from 'react'
import {
  Box,
  CalendarDays,
  CircleAlert,
  CircleCheck,
  CircleHelp,
  ListChecks,
  Percent,
  Plus,
  RotateCcw,
} from 'lucide-react'
import { Link } from 'react-router-dom'
import { inspectionsApi } from '../services/api'
import { useApiQuery } from '../hooks/useApiQuery'
import {
  dateRangeParams,
  formatNumber,
  formatPercent,
  validateDateRange,
} from '../utils/format'
import { DashboardCharts } from '../components/DashboardCharts'
import { EvolutionChart } from '../components/EvolutionChart'
import { DateFields } from '../components/DateFields'
import { EmptyState, ErrorState, Loading } from '../components/Feedback'
import { InspectionTable } from '../components/InspectionTable'
import { PageHeading } from '../components/PageHeading'
import type { DateFilters } from '../types/inspection'

import { ProductSelect } from '../components/ProductSelect'
import type { ProductType } from '../types/inspection'

const emptyDates: DateFilters = { from: '', to: '' }
export function DashboardPage() {
  const [productType, setProductType] = useState<ProductType | ''>('')
  const [draft, setDraft] = useState(emptyDates)
  const [dates, setDates] = useState(emptyDates)
  const [dateError, setDateError] = useState<string | null>(null)
  const stats = useApiQuery(
    useCallback(
      (signal) =>
        inspectionsApi.stats(
          { ...dateRangeParams(dates), productType },
          signal,
        ),
      [dates, productType],
    ),
  )
  const recent = useApiQuery(
    useCallback(
      (signal) =>
        inspectionsApi.list(
          { ...dateRangeParams(dates), productType, page: 0, size: 5 },
          signal,
        ),
      [dates, productType],
    ),
  )
  const data = stats.data
  const metrics = data
    ? [
        {
          label: 'Total de inspecciones',
          value: formatNumber(data.totalInspections),
          icon: Box,
          tone: 'blue',
          note: 'En el período seleccionado',
        },
        {
          label: 'Sin defectos visibles',
          value: formatNumber(data.noVisibleDefects),
          icon: CircleCheck,
          tone: 'green',
          note: 'Evaluación preliminar',
        },
        {
          label: 'Con defectos',
          value: formatNumber(data.defectsDetected),
          icon: CircleAlert,
          tone: 'red',
          note: 'Requieren atención',
        },
        {
          label: 'No evaluables',
          value: formatNumber(data.notEvaluable),
          icon: CircleHelp,
          tone: 'slate',
          note: 'Sin evaluación concluyente',
        },
        {
          label: 'Total de defectos',
          value: formatNumber(data.totalDefects),
          icon: ListChecks,
          tone: 'slate',
          note: 'En todas las inspecciones',
        },
        {
          label: 'Evaluables con defectos',
          value:
            data.noVisibleDefects + data.defectsDetected === 0
              ? '—'
              : formatPercent(data.defectivePercentage),
          icon: Percent,
          tone: 'blue',
          note:
            data.noVisibleDefects + data.defectsDetected === 0
              ? 'Sin inspecciones evaluables'
              : 'Excluye las no evaluables',
        },
      ]
    : []
  return (
    <>
      <PageHeading
        eyebrow="CONTROL DE CALIDAD"
        title="Dashboard"
        description="Una visión general de la calidad de cajas de cartón y cables USB."
        action={
          <Link className="button primary" to="/nueva-inspeccion">
            <Plus size={18} />
            Nueva inspección
          </Link>
        }
      />
      <form
        className="filter-bar dashboard-filters"
        onSubmit={(e) => {
          e.preventDefault()
          const error = validateDateRange(draft)
          setDateError(error)
          if (!error && (draft.from !== dates.from || draft.to !== dates.to))
            setDates({ ...draft })
        }}
      >
        <div className="filter-label">
          <CalendarDays size={18} />
          <span>Período de análisis</span>
        </div>
        <ProductSelect all value={productType} onChange={setProductType} />
        <DateFields value={draft} onChange={setDraft} />
        <button className="button secondary" type="submit">
          Aplicar período
        </button>
        <button
          type="button"
          className="button ghost"
          onClick={() => {
            setDraft(emptyDates)
            setDates(emptyDates)
            setProductType('')
            setDateError(null)
          }}
        >
          <RotateCcw size={15} />
          Todo el historial
        </button>
      </form>
      {dateError && (
        <p role="alert" className="field-error">
          {dateError}
        </p>
      )}
      {stats.loading && <Loading>Cargando indicadores de calidad…</Loading>}
      {stats.error && <ErrorState message={stats.error} retry={stats.retry} />}
      {data && (
        <>
          <div className="metrics-grid">
            {metrics.map(({ label, value, icon: Icon, tone, note }) => (
              <article key={label} className={`metric-card metric-${tone}`}>
                <div className="metric-top">
                  <span>{label}</span>
                  <span className="metric-icon">
                    <Icon size={19} />
                  </span>
                </div>
                <strong className="metric-value">{value}</strong>
                <p>{note}</p>
              </article>
            ))}
          </div>
        </>
      )}
      <EvolutionChart
        generalParams={{ ...dateRangeParams(dates), productType }}
        generalStats={stats}
      />
      {data && <DashboardCharts stats={data} />}
      <section className="panel recent-panel">
        <div className="panel-heading">
          <div>
            <h2>Inspecciones recientes</h2>
            <p>Las últimas inspecciones del período seleccionado</p>
          </div>
          <Link
            className="text-link"
            to={
              productType
                ? `/historial?productType=${productType}`
                : '/historial'
            }
          >
            Ver historial
          </Link>
        </div>
        {recent.loading ? (
          <Loading />
        ) : recent.error ? (
          <ErrorState message={recent.error} retry={recent.retry} />
        ) : recent.data && recent.data.content.length > 0 ? (
          <InspectionTable inspections={recent.data.content} />
        ) : (
          <EmptyState title="Aún no hay inspecciones en este período">
            Crea una inspección o cambia el intervalo de fechas.
          </EmptyState>
        )}
      </section>
      <p className="page-footnote">
        Todos los resultados son preliminares y requieren criterio humano.
      </p>
    </>
  )
}
