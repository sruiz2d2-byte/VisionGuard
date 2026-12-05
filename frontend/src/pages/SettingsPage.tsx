import { useCallback, useEffect, useRef, useState } from 'react'
import { Check, LoaderCircle, Save, Settings } from 'lucide-react'
import { PageHeading } from '../components/PageHeading'
import { ErrorState, Loading } from '../components/Feedback'
import { useApiQuery } from '../hooks/useApiQuery'
import { alertSettingsApi } from '../services/api'
import type { AlertSettings } from '../types/decision'
import { responseDurations, validateAlertSettings } from '../utils/decisions'

export function SettingsPage() {
  const query = useApiQuery(
    useCallback((signal) => alertSettingsApi.get(signal), []),
  )
  return (
    <>
      <PageHeading
        eyebrow="PREFERENCIAS"
        title="Configuración"
        description="Destinatario y plazo de respuesta de las alertas de calidad."
      />
      {query.loading ? (
        <Loading>Cargando configuración…</Loading>
      ) : query.error ? (
        <ErrorState message={query.error} retry={query.retry} />
      ) : (
        query.data && <AlertSettingsForm initial={query.data} />
      )}
    </>
  )
}

function AlertSettingsForm({ initial }: { initial: AlertSettings }) {
  const [settings, setSettings] = useState(initial)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [saved, setSaved] = useState(false)
  const request = useRef<AbortController | null>(null)
  useEffect(() => () => request.current?.abort(), [])

  async function save() {
    if (request.current) return
    const validation = validateAlertSettings(settings)
    setError(validation)
    setSaved(false)
    if (validation) return
    const controller = new AbortController()
    request.current = controller
    setSaving(true)
    try {
      const confirmed = await alertSettingsApi.update(
        { ...settings, recipient: settings.recipient.trim() },
        controller.signal,
      )
      if (!controller.signal.aborted) {
        setSettings(confirmed)
        setSaved(true)
      }
    } catch (failure) {
      if (!controller.signal.aborted)
        setError(
          failure instanceof Error
            ? failure.message
            : 'No se pudo confirmar el guardado.',
        )
    } finally {
      if (!controller.signal.aborted) {
        request.current = null
        setSaving(false)
      }
    }
  }

  return (
    <section className="panel alert-settings-panel">
      <div className="panel-heading">
        <h2>Configuración de alertas</h2>
        <Settings size={21} aria-hidden="true" />
      </div>
      <form
        noValidate
        aria-busy={saving}
        onSubmit={(event) => {
          event.preventDefault()
          void save()
        }}
      >
        <label className="field">
          <span>Correo destinatario</span>
          <input
            type="email"
            autoComplete="email"
            maxLength={320}
            value={settings.recipient}
            disabled={saving}
            aria-describedby="settings-hint settings-feedback"
            onChange={(event) => {
              setSettings({ ...settings, recipient: event.target.value })
              setSaved(false)
              setError(null)
            }}
          />
        </label>
        <label className="field">
          <span>Tiempo máximo de respuesta</span>
          <select
            value={settings.responseTimeoutSeconds}
            disabled={saving}
            onChange={(event) => {
              setSettings({
                ...settings,
                responseTimeoutSeconds: Number(event.target.value),
              })
              setSaved(false)
              setError(null)
            }}
          >
            {responseDurations.map((option) => (
              <option key={option.seconds} value={option.seconds}>
                {option.label}
              </option>
            ))}
          </select>
        </label>
        <p className="field-hint" id="settings-hint">
          Los cambios se aplicarán únicamente a nuevas inspecciones.
        </p>
        <p className="notice">
          El plazo comienza tras la aceptación del correo por el servidor SMTP.
          Si vence sin una decisión, la inspección se rechazará automáticamente.
        </p>
        <div id="settings-feedback">
          {error && (
            <p className="field-error" role="alert">
              {error}
            </p>
          )}
          {saved && (
            <p className="settings-saved" role="status">
              <Check size={18} />
              Configuración guardada correctamente.
            </p>
          )}
        </div>
        <button className="button primary" disabled={saving} type="submit">
          {saving ? (
            <LoaderCircle size={18} className="spin" />
          ) : (
            <Save size={18} />
          )}
          {saving ? 'Guardando…' : 'Guardar cambios'}
        </button>
      </form>
    </section>
  )
}
