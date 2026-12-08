import {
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
import { formatNumber } from '../utils/format'
import { defectLabels, severityColors, severityLabels } from '../utils/labels'
import { EmptyState } from './Feedback'

export function DashboardCharts({ stats }: { stats: InspectionStats }) {
  const byType = Object.entries(stats.defectsByType).map(([key, count]) => ({
    name: defectLabels[key as keyof typeof defectLabels],
    value: count ?? 0,
  }))
  const bySeverity = (Object.keys(severityLabels) as Severity[]).map((key) => ({
    name: severityLabels[key],
    value: stats.inspectionsBySeverity[key] ?? 0,
    color: severityColors[key],
  }))
  return (
    <>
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
              <div
                className="chart-area type-chart"
                style={{ height: Math.max(230, byType.length * 32) }}
                aria-hidden="true"
              >
                <ResponsiveContainer width="100%" height="100%" minWidth={0}>
                  <BarChart
                    data={byType}
                    layout="vertical"
                    margin={{ top: 4, left: 0, right: 24, bottom: 0 }}
                  >
                    <CartesianGrid
                      strokeDasharray="4 4"
                      horizontal={false}
                      stroke="var(--chart-grid)"
                    />
                    <XAxis
                      type="number"
                      allowDecimals={false}
                      tickLine={false}
                      axisLine={false}
                      tick={{ fill: 'var(--text-muted)', fontSize: 12 }}
                    />
                    <YAxis
                      type="category"
                      dataKey="name"
                      width={180}
                      tickLine={false}
                      axisLine={false}
                      tick={{ fill: 'var(--text-secondary)', fontSize: 12 }}
                    />
                    <Tooltip
                      contentStyle={{
                        background: 'var(--surface)',
                        borderColor: 'var(--border)',
                        color: 'var(--text)',
                        borderRadius: 8,
                      }}
                      itemStyle={{ color: 'var(--text)' }}
                      labelStyle={{ color: 'var(--text)' }}
                      cursor={{ fill: 'var(--surface-subtle)' }}
                    />
                    <Bar
                      dataKey="value"
                      name="Defectos"
                      fill="var(--primary)"
                      radius={[0, 4, 4, 0]}
                      isAnimationActive={false}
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
                      isAnimationActive={false}
                    >
                      {bySeverity
                        .filter((item) => item.value > 0)
                        .map((item) => (
                          <Cell key={item.name} fill={item.color} />
                        ))}
                    </Pie>
                    <Tooltip
                      contentStyle={{
                        background: 'var(--surface)',
                        borderColor: 'var(--border)',
                        color: 'var(--text)',
                        borderRadius: 8,
                      }}
                      itemStyle={{ color: 'var(--text)' }}
                      labelStyle={{ color: 'var(--text)' }}
                    />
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
