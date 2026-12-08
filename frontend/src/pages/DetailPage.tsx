import { useCallback } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ErrorState, Loading } from '../components/Feedback'
import { InspectionResults } from '../components/InspectionResults'
import { DecisionPanel } from '../components/DecisionPanel'
import { PageHeading } from '../components/PageHeading'
import { useApiQuery } from '../hooks/useApiQuery'
import { inspectionsApi } from '../services/api'

export function DetailPage() {
  const { id = '' } = useParams()
  const inspection = useApiQuery(
    useCallback((signal) => inspectionsApi.detail(id, signal), [id]),
  )
  return (
    <>
      <PageHeading
        eyebrow="TRAZABILIDAD / DETALLE"
        title="Detalle de inspección"
        description="Fotografía original y evaluación visual completa del producto."
        action={
          <Link className="button secondary" to="/historial">
            Volver al historial
          </Link>
        }
      />
      {inspection.loading ? (
        <Loading>Cargando inspección…</Loading>
      ) : inspection.error ? (
        <ErrorState message={inspection.error} retry={inspection.retry} />
      ) : (
        inspection.data && (
          <InspectionResults
            inspection={inspection.data}
            afterSummary={
              <DecisionPanel
                key={inspection.data.inspectionId}
                id={inspection.data.inspectionId}
              />
            }
          />
        )
      )}
    </>
  )
}
