import { useCallback, useState } from 'react'
import {
  ChevronLeft,
  ChevronRight,
  Plus,
  RotateCcw,
  Search,
  SlidersHorizontal,
} from 'lucide-react'
import { Link, useSearchParams } from 'react-router-dom'
import { DateFields } from '../components/DateFields'
import { EmptyState, ErrorState, Loading } from '../components/Feedback'
import { InspectionTable } from '../components/InspectionTable'
import { PageHeading } from '../components/PageHeading'
import { useApiQuery } from '../hooks/useApiQuery'
import { inspectionsApi } from '../services/api'
import type {
  ProductType,
  DateFilters,
  PreliminaryStatus,
  Severity,
} from '../types/inspection'
import {
  dateRangeParams,
  formatNumber,
  localTimezone,
  validateDateRange,
} from '../utils/format'
import { severityLabels, statusLabels } from '../utils/labels'

import { ProductSelect } from '../components/ProductSelect'

function filtersFromSearch(params: URLSearchParams) {
  return {
    boxId: params.get('boxId') ?? '',
    productType: (params.get('productType') ?? '') as ProductType | '',
    preliminaryStatus: (params.get('preliminaryStatus') ?? '') as
      PreliminaryStatus | '',
    estimatedSeverity: (params.get('estimatedSeverity') ?? '') as Severity | '',
    from: params.get('from') ?? '',
    to: params.get('to') ?? '',
  }
}

export function HistoryPage({
  mode = 'history',
}: {
  mode?: 'history' | 'reports'
}) {
  const reports = mode === 'reports'
  const [params, setParams] = useSearchParams()
  const [draft, setDraft] = useState(() => filtersFromSearch(params))
  const [error, setError] = useState<string | null>(null)
  const queryString = params.toString()
  const pageValue = Number(params.get('page') ?? '0')
  const page = Number.isInteger(pageValue) && pageValue >= 0 ? pageValue : 0
  const history = useApiQuery(
    useCallback(
      (signal) => {
        const filters = filtersFromSearch(new URLSearchParams(queryString))
        if (
          (filters.from && !/^\d{4}-\d{2}-\d{2}$/.test(filters.from)) ||
          (filters.to && !/^\d{4}-\d{2}-\d{2}$/.test(filters.to))
        )
          return Promise.reject(
            new Error(
              'El filtro de fechas de la URL no es válido. Limpia los filtros.',
            ),
          )
        const dateError = validateDateRange(filters)
        if (dateError) return Promise.reject(new Error(dateError))
        return inspectionsApi.list(
          { ...filters, ...dateRangeParams(filters), page, size: 10 },
          signal,
        )
      },
      [queryString, page],
    ),
  )
  function updateDates(dates: DateFilters) {
    setDraft((value) => ({ ...value, ...dates }))
  }
  function changePage(next: number) {
    const nextParams = new URLSearchParams(params)
    nextParams.set('page', String(next))
    setParams(nextParams)
  }
  function clear() {
    setDraft(filtersFromSearch(new URLSearchParams()))
    setParams({})
    setError(null)
  }
  const data = history.data
  return (
    <>
      <PageHeading
        eyebrow={reports ? 'DOCUMENTACIÓN DE CALIDAD' : 'TRAZABILIDAD'}
        title={reports ? 'Reportes de inspección' : 'Historial de inspecciones'}
        description={
          reports
            ? 'Busca inspecciones guardadas y descarga sus informes PDF individuales. No se vuelve a analizar la fotografía.'
            : 'Consulta los resultados y sigue cada inspección de tus productos.'
        }
        action={
          <Link className="button primary" to="/nueva-inspeccion">
            <Plus size={18} />
            Nueva inspección
          </Link>
        }
      />
      <form
        className="panel history-filters"
        onSubmit={(event) => {
          event.preventDefault()
          const message = validateDateRange(draft)
          setError(message)
          if (message) return
          const nextParams = new URLSearchParams()
          Object.entries(draft).forEach(([key, value]) => {
            if (value.trim()) nextParams.set(key, value.trim())
          })
          setParams(nextParams)
        }}
      >
        <div className="filter-title">
          <SlidersHorizontal size={17} />
          <h2>Filtrar inspecciones</h2>
        </div>
        <div className="history-filter-grid">
          <ProductSelect
            all
            value={draft.productType}
            onChange={(productType) => setDraft({ ...draft, productType })}
          />
          <label className="field search-field">
            <span>Identificador de producto</span>
            <div className="input-icon">
              <Search size={17} />
              <input
                placeholder="Buscar por identificador exacto"
                value={draft.boxId}
                maxLength={255}
                onChange={(e) => setDraft({ ...draft, boxId: e.target.value })}
              />
            </div>
          </label>
          <label className="field">
            <span>Estado preliminar</span>
            <select
              value={draft.preliminaryStatus}
              onChange={(e) =>
                setDraft({
                  ...draft,
                  preliminaryStatus: e.target.value as PreliminaryStatus | '',
                })
              }
            >
              <option value="">Todos los estados</option>
              {Object.entries(statusLabels).map(([value, text]) => (
                <option key={value} value={value}>
                  {text}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span>Gravedad</span>
            <select
              value={draft.estimatedSeverity}
              onChange={(e) =>
                setDraft({
                  ...draft,
                  estimatedSeverity: e.target.value as Severity | '',
                })
              }
            >
              <option value="">Todas las gravedades</option>
              {Object.entries(severityLabels).map(([value, text]) => (
                <option key={value} value={value}>
                  {text}
                </option>
              ))}
            </select>
          </label>
          <DateFields value={draft} onChange={updateDates} />
        </div>
        <div className="filter-actions">
          <p>
            Coincidencia exacta de identificador · Fechas en {localTimezone}
          </p>
          <div>
            <button className="button ghost" type="button" onClick={clear}>
              <RotateCcw size={16} />
              Limpiar filtros
            </button>
            <button className="button primary" type="submit">
              <Search size={16} />
              Buscar
            </button>
          </div>
        </div>
        {error && (
          <p className="field-error" role="alert">
            {error}
          </p>
        )}
      </form>
      <section className="panel history-panel">
        <div className="panel-heading">
          <div>
            <h2>Inspecciones registradas</h2>
            <p>
              {data
                ? `${formatNumber(data.totalElements)} resultados`
                : 'Resultados del historial'}{' '}
              · Un producto puede tener varias inspecciones
            </p>
          </div>
        </div>
        {history.loading ? (
          <Loading>Cargando historial…</Loading>
        ) : history.error ? (
          <ErrorState message={history.error} retry={history.retry} />
        ) : data?.content.length ? (
          <InspectionTable inspections={data.content} />
        ) : (
          <EmptyState title="No se encontraron inspecciones">
            Prueba otros filtros o crea una nueva inspección.
          </EmptyState>
        )}
        {data && data.totalPages > 0 && (
          <div className="pagination">
            <p>
              {data.content.length
                ? `${formatNumber(data.page * data.size + 1)}–${formatNumber(data.page * data.size + data.content.length)} de ${formatNumber(data.totalElements)}`
                : 'Sin resultados en esta página'}
            </p>
            <div>
              <button
                className="button secondary"
                disabled={data.first || history.loading}
                onClick={() => changePage(Math.max(0, data.page - 1))}
              >
                <ChevronLeft size={16} />
                Anterior
              </button>
              <span>
                Página {data.page + 1} de {data.totalPages}
              </span>
              <button
                className="button secondary"
                disabled={data.last || history.loading}
                onClick={() => changePage(data.page + 1)}
              >
                Siguiente
                <ChevronRight size={16} />
              </button>
            </div>
          </div>
        )}
        {data && !data.content.length && page > 0 && (
          <div className="pagination">
            <button className="button secondary" onClick={() => changePage(0)}>
              Volver a la primera página
            </button>
          </div>
        )}
      </section>
    </>
  )
}
