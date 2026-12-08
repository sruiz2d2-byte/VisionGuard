import { useEffect, useId, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { ImageOff, X } from 'lucide-react'

export function PhotoModal({
  src,
  boxId,
  onClose,
}: {
  src: string
  boxId: string
  onClose: () => void
}) {
  const closeButton = useRef<HTMLButtonElement>(null)
  const title = useId()
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    const previous =
      document.activeElement instanceof HTMLElement
        ? document.activeElement
        : null
    const originalOverflow = document.body.style.overflow
    const originalPadding = document.body.style.paddingRight
    const scrollbar = window.innerWidth - document.documentElement.clientWidth
    document.body.style.overflow = 'hidden'
    if (scrollbar > 0) document.body.style.paddingRight = `${scrollbar}px`
    closeButton.current?.focus()
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault()
        event.stopPropagation()
        onClose()
      }
      // El único control interactivo es el cierre; el foco permanece dentro del modal.
      if (event.key === 'Tab') {
        event.preventDefault()
        closeButton.current?.focus()
      }
    }
    document.addEventListener('keydown', onKey, true)
    const root = document.getElementById('root')
    const wasInert = root?.inert ?? false
    if (root) root.inert = true
    return () => {
      document.removeEventListener('keydown', onKey, true)
      document.body.style.overflow = originalOverflow
      document.body.style.paddingRight = originalPadding
      if (root) root.inert = wasInert
      if (previous?.isConnected) previous.focus({ preventScroll: true })
    }
  }, [onClose])
  return createPortal(
    <div
      className="photo-modal-backdrop"
      onClick={(event) => {
        if (event.target === event.currentTarget) onClose()
      }}
    >
      <section
        className="photo-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby={title}
      >
        <header>
          <div>
            <h2 id={title}>Fotografía original · {boxId}</h2>
            <p>Sin anotaciones · Inspección visual preliminar</p>
          </div>
          <button
            ref={closeButton}
            className="icon-button"
            type="button"
            aria-label="Cerrar fotografía ampliada"
            onClick={onClose}
          >
            <X size={22} />
          </button>
        </header>
        <div
          className="photo-modal-body"
          onClick={(event) => {
            if (event.target === event.currentTarget) onClose()
          }}
        >
          {failed ? (
            <div className="modal-image-error" role="status">
              <ImageOff size={36} />
              <strong>Fotografía no disponible</strong>
              <p>
                No se pudo cargar la imagen original. Cierra esta ventana y
                vuelve a intentarlo.
              </p>
            </div>
          ) : (
            <img
              src={src}
              alt={`Fotografía ampliada del producto ${boxId}`}
              onError={() => setFailed(true)}
            />
          )}
        </div>
      </section>
    </div>,
    document.body,
  )
}
