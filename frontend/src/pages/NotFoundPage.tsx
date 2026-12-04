import { Link } from 'react-router-dom'
import { PageHeading } from '../components/PageHeading'

export function NotFoundPage() {
  return (
    <>
      <PageHeading
        eyebrow="VISIONGUARD"
        title="Página no encontrada"
        description="La dirección solicitada no corresponde a una sección de VisionGuard."
      />
      <Link to="/" className="button primary">
        Volver al dashboard
      </Link>
    </>
  )
}
