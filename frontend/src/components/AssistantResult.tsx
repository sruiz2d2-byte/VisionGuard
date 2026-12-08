import { productLabels } from '../utils/products'
import { Link } from 'react-router-dom'
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { ArrowUpRight } from 'lucide-react'
import type { AssistantResponse, DocumentSource } from '../types/assistant'
import { formatDate, formatNumber, formatPercent } from '../utils/format'
import {
  defectLabels,
  severityColors,
  severityLabels,
  statusLabels,
} from '../utils/labels'
import { decisionLabels } from '../utils/decisions'
import { DecisionBadge } from './DecisionBadge'
import { SeverityBadge, StatusBadge } from './Badges'
import { knowledgeApi, isDocumentSource } from '../services/knowledgeApi'

const palette = [
  'var(--primary)',
  'var(--warning)',
  'var(--danger)',
  'var(--success)',
  'var(--text-muted)',
  'var(--link)',
  'var(--text-secondary)',
]
const tooltipStyle = {
  background: 'var(--surface)',
  borderColor: 'var(--border)',
  color: 'var(--text)',
  borderRadius: 8,
}

export function AssistantResult({
  response,
  compact = false,
}: {
  response: AssistantResponse
  compact?: boolean
}) {
  const preferred = compact
    ? [
        'totalInspections',
        'defectiveInspections',
        'highSeverity',
        'autoRejected',
      ]
    : response.intent.startsWith('DECISION')
      ? [
          'totalInspections',
          'pendingDecisions',
          'autoRejected',
          'expiredDecisions',
        ]
      : response.intent === 'DEFECT_COUNT'
        ? ['totalDefects', 'totalInspections', 'distinctBoxes']
        : response.intent === 'HYBRID_QUERY'
          ? [
              'totalInspections',
              'distinctBoxes',
              'totalDefects',
              'highSeverity',
              'defectivePercentage',
            ]
          : response.intent.startsWith('DEFECT')
            ? ['totalInspections', 'distinctBoxes', 'totalDefects']
            : [
                'totalInspections',
                'distinctBoxes',
                'highSeverity',
                'defectivePercentage',
              ]
  const metrics = preferred.flatMap((key) =>
    response.metrics.filter((m) => m.key === key),
  )
  return (
    <div className="assistant-result">
      {response.sourceKind && response.sourceKind !== 'NONE' && !compact && (
        <p className="assistant-period">
          Fuentes:{' '}
          {response.sourceKind === 'HYBRID'
            ? 'Inspecciones y documentos'
            : response.sourceKind === 'DOCUMENTS'
              ? 'Documentos'
              : 'Inspecciones'}
        </p>
      )}
      {response.period && (
        <p className="assistant-period">
          {response.period.label} · {response.period.timeZone}
        </p>
      )}
      <p className="assistant-answer">{response.answer}</p>
      <DocumentSources sources={response.sources ?? []} />
      {metrics.length > 0 && (
        <dl className="assistant-metrics">
          {metrics.map((metric) => (
            <div key={metric.key}>
              <dt>{metric.label}</dt>
              <dd>
                {metric.unit === '%'
                  ? formatPercent(metric.value)
                  : formatNumber(metric.value)}
              </dd>
            </div>
          ))}
        </dl>
      )}
      {!compact && <AppliedFilters response={response} />}
      {!compact && response.visualization && (
        <AssistantChart chart={response.visualization} />
      )}
      {response.comparison && (
        <div className="assistant-comparison">
          <small>
            Periodo anterior: {response.comparison.period.label} ·{' '}
            {response.comparison.period.timeZone}
          </small>
          <p>
            {formatNumber(response.comparison.metrics.totalInspections ?? 0)}{' '}
            inspecciones anteriores ·{' '}
            {response.comparison.defectChangePercentage === null
              ? 'Variación porcentual de defectos no disponible'
              : `${formatPercent(response.comparison.defectChangePercentage)} de variación en defectos`}
          </p>
        </div>
      )}
      {!compact && response.relatedInspections.length > 0 && (
        <div
          className="assistant-related"
          aria-label="Inspecciones relacionadas"
        >
          {response.relatedInspections.map((inspection) => (
            <article
              key={inspection.inspectionId}
              className="assistant-inspection"
            >
              <Link
                to={`/inspecciones/${encodeURIComponent(inspection.inspectionId)}`}
                className="assistant-inspection-link"
                aria-label={`Ver detalle de ${inspection.boxId}`}
              >
                <strong>
                  {inspection.boxId} ·{' '}
                  {productLabels[inspection.productType ?? 'BOX']}
                </strong>
                <span>
                  Ver detalle <ArrowUpRight size={15} />
                </span>
              </Link>
              <time dateTime={inspection.analyzedAt}>
                {formatDate(inspection.analyzedAt)}
              </time>
              <div className="assistant-badges">
                <StatusBadge value={inspection.preliminaryStatus} />
                <SeverityBadge value={inspection.estimatedSeverity} />
                <DecisionBadge
                  availability={
                    inspection.decision === 'NOT_REQUIRED' ||
                    inspection.decision === 'NOT_REGISTERED'
                      ? inspection.decision
                      : 'REGISTERED'
                  }
                  status={
                    inspection.decision === 'NOT_REQUIRED' ||
                    inspection.decision === 'NOT_REGISTERED'
                      ? null
                      : inspection.decision
                  }
                />
              </div>
              <details>
                <summary>Hallazgos del registro</summary>
                <p>
                  {inspection.defectTypes
                    .map((t) => defectLabels[t])
                    .join(', ') || 'Sin defectos individuales registrados'}
                </p>
                <p>{inspection.description}</p>
                {inspection.recommendations.length > 0 && (
                  <ul>
                    {inspection.recommendations.map((item, index) => (
                      <li key={index}>{item}</li>
                    ))}
                  </ul>
                )}
              </details>
            </article>
          ))}
        </div>
      )}
      {response.warnings.length > 0 && (
        <details className="assistant-warnings">
          <summary>Alcance y limitaciones ({response.warnings.length})</summary>
          <ul>
            {response.warnings.map((warning, index) => (
              <li key={index}>{warning}</li>
            ))}
          </ul>
        </details>
      )}
    </div>
  )
}

function SourceLink({ source }: { source: DocumentSource }) {
  return (
    <a
      href={knowledgeApi.fileUrl(source.documentId, source.pageStart)}
      target="_blank"
      rel="noopener noreferrer"
    >
      {source.documentName} ·{' '}
      {source.pageStart === source.pageEnd
        ? `Página ${source.pageStart}`
        : `Páginas ${source.pageStart}–${source.pageEnd}`}
      <ArrowUpRight size={14} aria-hidden="true" />
    </a>
  )
}

function DocumentSources({ sources }: { sources: DocumentSource[] }) {
  // Keep original positions: [n] in the answer always identifies sources[n - 1].
  const valid = sources
    .map((source, index) => ({ source, reference: index + 1 }))
    .filter(({ source }) => isDocumentSource(source))
  const groups = new Map<
    string,
    { source: DocumentSource; references: number[] }
  >()
  for (const { source, reference } of valid) {
    const key = `${source.documentId}:${source.pageStart}:${source.pageEnd}`
    const group = groups.get(key)
    if (group) group.references.push(reference)
    else groups.set(key, { source, references: [reference] })
  }
  if (!valid.length) return null
  return (
    <section className="assistant-sources" aria-label="Fuentes documentales">
      <h3>Fuentes documentales</h3>
      <ul className="assistant-source-references">
        {[...groups.entries()].map(([key, { source, references }]) => (
          <li key={key}>
            <span>{references.map((n) => `[${n}]`).join(' ')} </span>
            <SourceLink source={source} />
          </li>
        ))}
      </ul>
      <p className="assistant-evidence-notice">
        Evidencia verificable en el PDF original.
      </p>
      <details className="assistant-evidence">
        <summary>Ver evidencia documental</summary>
        <ol className="assistant-evidence-passages">
          {valid.map(({ source, reference }) => (
            <li key={`${source.chunkId}:${reference}`} value={reference}>
              <span>[{reference}] </span>
              <SourceLink source={source} />
              <blockquote>{source.excerpt}</blockquote>
            </li>
          ))}
        </ol>
        <small>
          Si el visor no salta automáticamente, busca la página indicada en el
          PDF.
        </small>
      </details>
    </section>
  )
}

function AppliedFilters({ response }: { response: AssistantResponse }) {
  const filters = response.appliedFilters
  const items = [
    filters.productType
      ? `Producto: ${productLabels[filters.productType]}`
      : 'Productos: cajas y cables USB',
    filters.boxId && `Identificador: ${filters.boxId}`,
    filters.inspectionId && `Registro: ${filters.inspectionId}`,
    filters.status && `Estado: ${statusLabels[filters.status]}`,
    filters.severity && `Gravedad global: ${severityLabels[filters.severity]}`,
    filters.defectType && `Defecto: ${defectLabels[filters.defectType]}`,
    filters.defectSeverity &&
      `Gravedad del defecto: ${severityLabels[filters.defectSeverity]}`,
    filters.decisions?.length > 0 &&
      `Decisiones: ${filters.decisions.map((d) => (d === 'NOT_REQUIRED' ? 'No requiere decisión' : d === 'NOT_REGISTERED' ? 'Sin ciclo registrado' : decisionLabels[d])).join(', ')}`,
    filters.expired === true && 'Plazos pendientes vencidos',
    filters.expired === false && 'Plazos pendientes vigentes',
  ].filter(Boolean)
  return items.length > 0 ? (
    <p className="assistant-period">Filtros: {items.join(' · ')}</p>
  ) : null
}

export function AssistantChart({
  chart,
}: {
  chart: NonNullable<AssistantResponse['visualization']>
}) {
  if (!chart.points.length) return null
  return (
    <figure className="assistant-chart">
      <figcaption>{chart.title}</figcaption>
      <div className="assistant-chart-canvas" aria-hidden="true">
        <ResponsiveContainer width="100%" height="100%" minWidth={0}>
          {chart.type === 'donut' ? (
            <PieChart>
              <Pie
                data={chart.points}
                dataKey="value"
                nameKey="label"
                innerRadius="55%"
                outerRadius="85%"
                isAnimationActive={false}
              >
                {chart.points.map((p, i) => (
                  <Cell
                    key={p.key}
                    fill={
                      severityColors[p.key as keyof typeof severityColors] ??
                      palette[i % palette.length]
                    }
                  />
                ))}
              </Pie>
              <Tooltip
                contentStyle={tooltipStyle}
                itemStyle={{ color: 'var(--text)' }}
              />
            </PieChart>
          ) : chart.type === 'line' ? (
            <LineChart data={chart.points} margin={{ left: 0, right: 12 }}>
              <CartesianGrid stroke="var(--chart-grid)" strokeDasharray="4 4" />
              <XAxis
                dataKey="label"
                tick={{ fill: 'var(--text-muted)', fontSize: 11 }}
              />
              <YAxis
                allowDecimals={false}
                tick={{ fill: 'var(--text-muted)', fontSize: 11 }}
              />
              <Tooltip
                contentStyle={tooltipStyle}
                itemStyle={{ color: 'var(--text)' }}
              />
              <Line
                type="linear"
                dataKey="value"
                name="Inspecciones"
                stroke="var(--primary)"
                strokeWidth={2}
                isAnimationActive={false}
              />
            </LineChart>
          ) : (
            <BarChart
              data={chart.points}
              layout="vertical"
              margin={{ left: 0, right: 12 }}
            >
              <CartesianGrid
                stroke="var(--chart-grid)"
                strokeDasharray="4 4"
                horizontal={false}
              />
              <XAxis
                type="number"
                allowDecimals={false}
                tick={{ fill: 'var(--text-muted)', fontSize: 11 }}
              />
              <YAxis
                type="category"
                dataKey="label"
                width={130}
                tick={{ fill: 'var(--text-secondary)', fontSize: 11 }}
              />
              <Tooltip
                contentStyle={tooltipStyle}
                itemStyle={{ color: 'var(--text)' }}
              />
              <Bar
                dataKey="value"
                name="Cantidad"
                fill="var(--primary)"
                maxBarSize={22}
                isAnimationActive={false}
              />
            </BarChart>
          )}
        </ResponsiveContainer>
      </div>
      <details className="chart-data">
        <summary>Ver datos de la gráfica</summary>
        <ul>
          {chart.points.map((point) => (
            <li key={point.key}>
              {point.label}: {formatNumber(point.value)}
            </li>
          ))}
        </ul>
      </details>
    </figure>
  )
}
