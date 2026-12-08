import { ImageOff, RotateCcw } from 'lucide-react'
import { useCallback, useState } from 'react'
import { inspectionsApi } from '../services/api'
import { PhotoModal } from './PhotoModal'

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
  const [expanded, setExpanded] = useState(false)
  const close = useCallback(() => setExpanded(false), [])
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
    <>
      <button
        type="button"
        className={
          thumbnail
            ? 'photo-trigger thumbnail-trigger'
            : 'photo-trigger original-trigger'
        }
        aria-label={`Ampliar fotografía del producto ${boxId}`}
        onClick={() => setExpanded(true)}
      >
        <img
          key={attempt}
          src={inspectionsApi.imageUrl(id)}
          alt={`Fotografía original del producto ${boxId}`}
          className={thumbnail ? 'thumbnail' : 'inspection-photo'}
          loading={thumbnail ? 'lazy' : 'eager'}
          onError={() => setFailed(true)}
        />
      </button>
      {expanded && (
        <PhotoModal
          src={inspectionsApi.imageUrl(id)}
          boxId={boxId}
          onClose={close}
        />
      )}
    </>
  )
}
