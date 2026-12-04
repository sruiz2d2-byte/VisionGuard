import { BarChart3, MessageSquareText } from 'lucide-react'
import { Link } from 'react-router-dom'
import { PageHeading } from '../components/PageHeading'

export function ComingSoonPage({
  feature,
}: {
  feature: 'reports' | 'assistant'
}) {
  const reports = feature === 'reports'
  const Icon = reports ? BarChart3 : MessageSquareText
  return (
    <>
      <PageHeading
        eyebrow="VISIONGUARD"
        title={reports ? 'Reportes' : 'Asistente IA'}
        description={
          reports
            ? 'Información de calidad para apoyar tus decisiones.'
            : 'Un espacio para consultar y comprender tus inspecciones.'
        }
      />
      <section className="panel coming-soon">
        <div className="coming-icon">
          <Icon size={34} />
        </div>
        <span className="badge severity-LOW">Próximamente</span>
        <h2>
          {reports
            ? 'Los reportes están en camino'
            : 'Tu asistente estará aquí'}
        </h2>
        <p>
          {reports
            ? 'La generación y exportación de reportes todavía no está implementada. Puedes consultar los indicadores actuales en el dashboard.'
            : 'El asistente conversacional todavía no está implementado. Por ahora puedes revisar los resultados y las recomendaciones de cada inspección.'}
        </p>
        <Link className="button secondary" to={reports ? '/' : '/historial'}>
          {reports ? 'Consultar dashboard' : 'Consultar historial'}
        </Link>
      </section>
    </>
  )
}
