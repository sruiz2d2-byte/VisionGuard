import { ImageOff, RotateCcw } from 'lucide-react'
import { useState } from 'react'
import { inspectionsApi } from '../services/api'

export function InspectionImage({
  id,
  available,
  boxId,
  thumbnail = false,
}: {
  id: string
  available: boolean
  boxId: string
  thumbnail?: boolean
}) {
  const [failed, setFailed] = useState(false)
  const [attempt, setAttempt] = useState(0)
  if (!available || failed)
    return (
      <div
        className={thumbnail ? 'thumbnail image-missing' : 'image-placeholder'}
      >
        <ImageOff size={thumbnail ? 20 : 38} aria-hidden="true" />
        {thumbnail ? (
          <span className="sr-only">
            {failed ? 'Fotografía no disponible' : 'Sin fotografía'}
          </span>
        ) : (
          <>
            <strong>
              {failed
                ? 'No se pudo cargar la fotografía'
                : 'Sin fotografía asociada'}
            </strong>
            <p>
              {failed
                ? 'La imagen no está disponible en este momento.'
                : 'Esta inspección antigua conserva sus resultados, pero no tiene una fotografía guardada.'}
            </p>
            {failed && (
              <button
                className="button secondary"
                onClick={() => {
                  setFailed(false)
                  setAttempt((n) => n + 1)
                }}
              >
                <RotateCcw size={16} />
                Reintentar imagen
              </button>
            )}
          </>
        )}
      </div>
    )
  return (
    <img
      key={attempt}
      src={inspectionsApi.imageUrl(id)}
      alt={`Fotografía original de la caja ${boxId}`}
      className={thumbnail ? 'thumbnail' : 'inspection-photo'}
      loading={thumbnail ? 'lazy' : 'eager'}
      onError={() => setFailed(true)}
    />
  )
}
