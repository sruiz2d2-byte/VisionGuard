import { useEffect, useRef, useState } from 'react'
import { downloadInspectionReport } from '../services/reportDownloads'

export function useReportDownload(id: string) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const lock = useRef(false)
  const mounted = useRef(true)
  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
    }
  }, [])
  async function download() {
    if (lock.current) return
    lock.current = true
    setPending(true)
    setError(null)
    try {
      await downloadInspectionReport(id)
    } catch (cause) {
      if (mounted.current)
        setError(
          cause instanceof Error
            ? cause.message
            : 'No se pudo descargar el reporte PDF.',
        )
    } finally {
      lock.current = false
      if (mounted.current) setPending(false)
    }
  }
  return { pending, error, download }
}
