import { useCallback, useEffect, useState } from 'react'

type QueryState<T> = { data: T | null; loading: boolean; error: string | null }

// La función debe conservar su identidad con useCallback para definir cuándo volver a consultar.
export function useApiQuery<T>(
  query: ((signal: AbortSignal) => Promise<T>) | null,
) {
  const [state, setState] = useState<QueryState<T>>({
    data: null,
    loading: true,
    error: null,
  })
  const [attempt, setAttempt] = useState(0)
  const retry = useCallback(() => setAttempt((value) => value + 1), [])
  useEffect(() => {
    if (!query) return
    const controller = new AbortController()
    let active = true
    const run = async () => {
      setState({ data: null, loading: true, error: null })
      try {
        const data = await query(controller.signal)
        if (active) setState({ data, loading: false, error: null })
      } catch (error) {
        if (active && !controller.signal.aborted)
          setState({
            data: null,
            loading: false,
            error:
              error instanceof Error
                ? error.message
                : 'Ocurrió un error inesperado.',
          })
      }
    }
    // El montaje de comprobación de StrictMode se cancela antes de iniciar HTTP.
    void Promise.resolve().then(() => {
      if (active) return run()
    })
    return () => {
      active = false
      controller.abort()
    }
  }, [query, attempt])
  return query
    ? { ...state, retry }
    : { data: null, loading: false, error: null, retry }
}
