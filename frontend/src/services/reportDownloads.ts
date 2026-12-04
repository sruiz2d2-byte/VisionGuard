import { inspectionsApi } from './api'

const activeDownloads = new Map<string, Promise<void>>()

// Una sola solicitud y una sola descarga por inspección, incluso entre distintas pantallas.
export function downloadInspectionReport(id: string): Promise<void> {
  const active = activeDownloads.get(id)
  if (active) return active
  const task = (async () => {
    const { blob, filename } = await inspectionsApi.report(id)
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    try {
      anchor.href = url
      anchor.download = filename
      anchor.hidden = true
      document.body.appendChild(anchor)
      anchor.click()
    } finally {
      anchor.remove()
      // Permite al navegador iniciar la descarga antes de liberar el objeto temporal.
      window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    }
  })().finally(() => activeDownloads.delete(id))
  activeDownloads.set(id, task)
  return task
}
