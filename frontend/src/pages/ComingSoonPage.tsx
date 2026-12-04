import { MessageSquareText } from 'lucide-react'
import { Link } from 'react-router-dom'
import { PageHeading } from '../components/PageHeading'

export function ComingSoonPage() {
  return (
    <>
      <PageHeading
        eyebrow="VISIONGUARD"
        title="Asistente IA"
        description="Un espacio para consultar y comprender tus inspecciones."
      />
      <section className="panel coming-soon">
        <div className="coming-icon">
          <MessageSquareText size={34} />
        </div>
        <span className="badge severity-LOW">Próximamente</span>
        <h2>Tu asistente estará aquí</h2>
        <p>
          El asistente conversacional todavía no está implementado. Por ahora
          puedes revisar los resultados y las recomendaciones de cada
          inspección.
        </p>
        <Link className="button secondary" to="/historial">
          Consultar historial
        </Link>
      </section>
    </>
  )
}
