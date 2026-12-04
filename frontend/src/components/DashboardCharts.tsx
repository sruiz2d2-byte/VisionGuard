import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import type { InspectionStats, Severity } from '../types/inspection'
import { formatNumber, formatUtcDay } from '../utils/format'
import { defectLabels, severityColors, severityLabels } from '../utils/labels'
import { EmptyState } from './Feedback'

export function DashboardCharts({ stats }: { stats: InspectionStats }) {
  const daily = stats.dailyEvolution.map((item) => ({
    ...item,
    label: formatUtcDay(item.date),
  }))
  const byType = Object.entries(defectLabels).map(([key, name]) => ({
    name,
    value: stats.defectsByType[key as keyof typeof defectLabels] ?? 0,
  }))
  const bySeverity = (Object.keys(severityLabels) as Severity[]).map((key) => ({
    name: severityLabels[key],
    value: stats.inspectionsBySeverity[key] ?? 0,
    color: severityColors[key],
  }))
  return (
    <>
      <section className="panel daily-panel">
        <div className="panel-heading">
          <div>
            <h2>Evolución de inspecciones</h2>
            <p>Volumen diario de inspecciones realizadas</p>
          </div>
          <span className="chart-key">
            <span />
            Inspecciones
          </span>
        </div>
        {daily.length === 0 ? (
          <EmptyState title="Aún no hay actividad en este período" />
        ) : (
          <>
            <div className="chart-area" aria-hidden="true">
              <ResponsiveContainer width="100%" height="100%" minWidth={0}>
                <AreaChart
                  data={daily}
                  margin={{ top: 12, right: 18, left: -20, bottom: 0 }}
                >
                  <CartesianGrid
                    strokeDasharray="4 4"
                    vertical={false}
                    stroke="#e8edf4"
                  />
                  <XAxis
                    dataKey="label"
                    tickLine={false}
                    axisLine={false}
                    tick={{ fill: '#64748b', fontSize: 12 }}
                    minTickGap={35}
                  />
                  <YAxis
                    allowDecimals={false}
                    tickLine={false}
                    axisLine={false}
                    tick={{ fill: '#64748b', fontSize: 12 }}
                  />
                  <Tooltip
                    labelFormatter={(_, payload) =>
                      payload?.[0]?.payload?.date ?? ''
                    }
                    contentStyle={{ borderRadius: 10, borderColor: '#e2e8f0' }}
                  />
                  <Area
                    type="linear"
                    dataKey="totalInspections"
                    name="Inspecciones"
                    stroke="#2563eb"
                    strokeWidth={2.5}
                    fill="#eff6ff"
                    dot={{ r: 3, fill: '#2563eb', strokeWidth: 0 }}
                  />
                </AreaChart>
              </ResponsiveContainer>
            </div>
            <details className="chart-data">
              <summary>Ver datos de la gráfica</summary>
              <ul>
                {daily.map((item) => (
                  <li key={item.date}>
                    {item.date}: {formatNumber(item.totalInspections)}{' '}
                    inspecciones
                  </li>
                ))}
              </ul>
            </details>
          </>
        )}
        <p className="chart-footnote">
          Los días se agrupan en UTC. Los filtros representan días completos de
          tu zona horaria local.
        </p>
      </section>
      <div className="charts-grid">
        <section className="panel">
          <div className="panel-heading">
            <div>
              <h2>Defectos por tipo</h2>
              <p>Distribución de los defectos detectados</p>
            </div>
          </div>
          {stats.totalDefects === 0 ? (
            <EmptyState title="Sin defectos registrados" />
          ) : (
            <>
              <div className="chart-area type-chart" aria-hidden="true">
                <ResponsiveContainer width="100%" height="100%" minWidth={0}>
                  <BarChart
                    data={byType}
                    layout="vertical"
                    margin={{ top: 4, left: 0, right: 24, bottom: 0 }}
                  >
                    <CartesianGrid
                      strokeDasharray="4 4"
                      horizontal={false}
                      stroke="#e8edf4"
                    />
                    <XAxis
                      type="number"
                      allowDecimals={false}
                      tickLine={false}
                      axisLine={false}
                      tick={{ fill: '#64748b', fontSize: 12 }}
                    />
                    <YAxis
                      type="category"
                      dataKey="name"
                      width={135}
                      tickLine={false}
                      axisLine={false}
                      tick={{ fill: '#475569', fontSize: 12 }}
                    />
                    <Tooltip cursor={{ fill: '#f8fafc' }} />
                    <Bar
                      dataKey="value"
                      name="Defectos"
                      fill="#2563eb"
                      radius={[0, 4, 4, 0]}
                      maxBarSize={17}
                    />
                  </BarChart>
                </ResponsiveContainer>
              </div>
              <details className="chart-data">
                <summary>Ver datos por tipo</summary>
                <ul>
                  {byType.map((item) => (
                    <li key={item.name}>
                      {item.name}: {formatNumber(item.value)}
                    </li>
                  ))}
                </ul>
              </details>
            </>
          )}
        </section>
        <section className="panel">
          <div className="panel-heading">
            <div>
              <h2>Inspecciones por gravedad</h2>
              <p>Gravedad global estimada por la IA</p>
            </div>
          </div>
          {stats.totalInspections === 0 ? (
            <EmptyState title="Sin inspecciones registradas" />
          ) : (
            <div className="severity-chart">
              <div className="donut-wrapper" aria-hidden="true">
                <ResponsiveContainer width="100%" height="100%" minWidth={0}>
                  <PieChart>
                    <Pie
                      data={bySeverity.filter((item) => item.value > 0)}
                      dataKey="value"
                      nameKey="name"
                      innerRadius="65%"
                      outerRadius="88%"
                      paddingAngle={2}
                      stroke="none"
                    >
                      {bySeverity
                        .filter((item) => item.value > 0)
                        .map((item) => (
                          <Cell key={item.name} fill={item.color} />
                        ))}
                    </Pie>
                    <Tooltip />
                  </PieChart>
                </ResponsiveContainer>
                <div className="donut-center">
                  <strong>{formatNumber(stats.totalInspections)}</strong>
                  <span>inspecciones</span>
                </div>
              </div>
              <ul className="chart-legend">
                {bySeverity.map((item) => (
                  <li key={item.name}>
                    <span className="legend-name">
                      <i style={{ background: item.color }} />
                      {item.name}
                    </span>
                    <strong>{formatNumber(item.value)}</strong>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </section>
      </div>
    </>
  )
}
