import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { AnalysisContext } from '../hooks/analysisContext'
import { ApiError, inspectionsApi } from '../services/api'
import type { InspectionResponse, ProductType } from '../types/inspection'

// Vive por encima de las rutas: cambiar de pantalla no permite enviar un segundo análisis.
export function AnalysisProvider({ children }: { children: ReactNode }) {
  const lock = useRef(false)
  const [pending, setPending] = useState(false)
  const [result, setResult] = useState<InspectionResponse | null>(null)
  const [error, setError] = useState<string | null>(null)
  useEffect(() => {
    if (!pending) return
    const onBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault()
    }
    window.addEventListener('beforeunload', onBeforeUnload)
    return () => window.removeEventListener('beforeunload', onBeforeUnload)
  }, [pending])

  async function analyze(
    boxId: string,
    image: File,
    productType: ProductType = 'BOX',
  ) {
    if (lock.current) return
    lock.current = true
    setPending(true)
    setError(null)
    setResult(null)
    try {
      setResult(await inspectionsApi.analyze(boxId, image, productType))
    } catch (cause) {
      const message =
        cause instanceof Error
          ? cause.message
          : 'No se pudo completar el análisis.'
      const uncertain =
        cause instanceof ApiError &&
        (cause.status === 0 ||
          cause.status >= 500 ||
          cause.code === 'INVALID_RESPONSE')
      setError(
        `${message}${uncertain ? ' Revisa el historial antes de volver a enviar la imagen: la inspección podría haberse guardado.' : ''}`,
      )
    } finally {
      lock.current = false
      setPending(false)
    }
  }
  function reset() {
    if (!lock.current) {
      setResult(null)
      setError(null)
    }
  }
  return (
    <AnalysisContext.Provider
      value={{ pending, result, error, analyze, reset }}
    >
      {children}
    </AnalysisContext.Provider>
  )
}
