import { useRef, useState } from 'react'
import { Download, FileText, LoaderCircle } from 'lucide-react'
import { Link } from 'react-router-dom'
import { DateFields } from '../components/DateFields'
import { PageHeading } from '../components/PageHeading'
import { ProductSelect } from '../components/ProductSelect'
import { consolidatedReport, type ReportPeriod } from '../services/reportsApi'
import { saveReport } from '../services/reportDownloads'
import type { DateFilters, ProductType } from '../types/inspection'
import { validateDateRange } from '../utils/format'
import './ReportsPage.css'

export function ReportsPage() {
  const [product, setProduct] = useState<ProductType | ''>('')
  const [period, setPeriod] = useState<ReportPeriod>('ALL')
  const [dates, setDates] = useState<DateFilters>({ from: '', to: '' })
  const [includeCharts, setIncludeCharts] = useState(true)
  const [includeDetails, setIncludeDetails] = useState(true)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [success, setSuccess] = useState(false)
  const active = useRef(false)

  async function generate() {
    if (active.current) return
    setError(null)
    setSuccess(false)
    if (period === 'CUSTOM') {
      const message =
        !dates.from || !dates.to
          ? 'Indica la fecha inicial y la fecha final.'
          : validateDateRange(dates)
      if (message) {
        setError(message)
        return
      }
    }
    active.current = true
    setLoading(true)
    try {
      saveReport(
        await consolidatedReport({
          productType: product || undefined,
          period,
          ...(period === 'CUSTOM' ? dates : {}),
          includeCharts,
          includeDetails,
        }),
      )
      setSuccess(true)
    } catch (cause) {
      setError(
        cause instanceof Error
          ? cause.message
          : 'No se pudo descargar el reporte. Inténtalo de nuevo.',
      )
    } finally {
      active.current = false
      setLoading(false)
    }
  }

  return (
    <>
      <PageHeading
        eyebrow="DOCUMENTACIÓN DE CALIDAD"
        title="Reportes de calidad"
        description="Genera informes consolidados a partir de tus inspecciones registradas."
      />
      <div className="reports-layout">
        <form
          className="panel report-configuration"
          aria-label="Configuración del reporte"
          noValidate
          onChange={() => {
            setError(null)
            setSuccess(false)
          }}
          onSubmit={(event) => {
            event.preventDefault()
            void generate()
          }}
        >
          <div className="panel-heading">
            <div>
              <h2>Configuración del reporte</h2>
              <p>Selecciona el alcance y el contenido de tu informe PDF.</p>
            </div>
            <FileText size={24} aria-hidden="true" />
          </div>
          <fieldset disabled={loading} className="report-fields">
            <legend className="sr-only">Filtros y contenido</legend>
            <div className="report-filter-grid">
              <ProductSelect all value={product} onChange={setProduct} />
              <label className="field">
                <span>Periodo</span>
                <select
                  value={period}
                  onChange={(event) =>
                    setPeriod(event.target.value as ReportPeriod)
                  }
                >
                  <option value="ALL">Todo el historial</option>
                  <option value="LAST_30_DAYS">Últimos 30 días</option>
                  <option value="CUSTOM">Rango personalizado</option>
                </select>
              </label>
              {period === 'CUSTOM' && (
                <DateFields value={dates} onChange={setDates} />
              )}
            </div>
            <p className="field-hint">
              Fechas en America/Mexico_City. Se incluyen completos los días
              seleccionados. Últimos 30 días incluye hoy y los 29 días
              anteriores.
            </p>
            <fieldset className="report-content">
              <legend>Contenido</legend>
              <label>
                <input
                  type="checkbox"
                  checked={includeCharts}
                  onChange={(event) => setIncludeCharts(event.target.checked)}
                />
                <span>Incluir gráficas y distribución de defectos</span>
              </label>
              <label>
                <input
                  type="checkbox"
                  checked={includeDetails}
                  onChange={(event) => setIncludeDetails(event.target.checked)}
                />
                <span>Incluir tabla detallada de inspecciones</span>
              </label>
            </fieldset>
          </fieldset>
          <div className="report-submit">
            <button className="button primary" type="submit" disabled={loading}>
              {loading ? (
                <LoaderCircle size={18} className="spin" aria-hidden="true" />
              ) : (
                <Download size={18} aria-hidden="true" />
              )}
              {loading ? 'Generando PDF…' : 'Generar y descargar PDF'}
            </button>
            <div aria-live="polite" role="status">
              {loading && (
                <p>Preparando el informe con tus inspecciones registradas…</p>
              )}
              {success && <p>PDF generado. Se ha iniciado la descarga.</p>}
            </div>
            {error && (
              <p className="field-error" role="alert">
                {error}
              </p>
            )}
          </div>
        </form>
        <aside className="panel report-overview">
          <h2>Un informe listo para compartir</h2>
          <p>
            El PDF incluye el resumen ejecutivo, los resultados preliminares y
            las decisiones de calidad registradas.
          </p>
          <p>
            Las gráficas separan los defectos por producto. Puedes omitirlas o
            descargar un resumen sin la tabla detallada.
          </p>
          <p>
            La evaluación visual asistida por IA requiere revisión humana cuando
            corresponda. El informe no constituye una certificación industrial
            oficial.
          </p>
          <div className="report-individuals">
            <h2>Reportes individuales</h2>
            <p>
              Consulta la trazabilidad y descarga el PDF de cada inspección
              desde Historial.
            </p>
            <Link className="text-link" to="/historial">
              Ver informes individuales en Historial
            </Link>
          </div>
        </aside>
      </div>
    </>
  )
}
