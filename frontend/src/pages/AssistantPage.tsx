import { useCallback, useEffect, useRef, useState } from 'react'
import {
  ArrowUp,
  LoaderCircle,
  Plus,
  RefreshCw,
  ShieldCheck,
} from 'lucide-react'
import { PageHeading } from '../components/PageHeading'
import { AssistantResult } from '../components/AssistantResult'
import { useAssistant } from '../hooks/assistantContext'
import { useApiQuery } from '../hooks/useApiQuery'
import { assistantApi } from '../services/assistantApi'
import { formatDate } from '../utils/format'
import './assistant.css'

const suggestions = [
  '¿Cuántas inspecciones hicimos esta semana?',
  '¿Cuál es el defecto más frecuente?',
  'Muéstrame las inspecciones con gravedad alta.',
  '¿Cuántas inspecciones fueron rechazadas automáticamente?',
  'Compara esta semana con la anterior.',
  '¿Qué problemas predominan en nuestras cajas?',
  '¿Cuántos cables USB inspeccionamos esta semana?',
  'Compara las inspecciones de cajas y cables.',
  '¿Qué indica el manual USB sobre aislamiento dañado?',
  '¿Qué criterios establecen los manuales sobre roturas?',
  'Según los manuales, ¿qué revisar en las cajas con roturas esta semana?',
]

export function AssistantPage() {
  const { messages, pending, error, send, retry, reset } = useAssistant()
  const [question, setQuestion] = useState('')
  const end = useRef<HTMLDivElement>(null)
  const input = useRef<HTMLTextAreaElement>(null)
  const overviewQuery = useCallback(
    (signal: AbortSignal) => assistantApi.overview(signal),
    [],
  )
  const overview = useApiQuery(overviewQuery)
  useEffect(() => {
    if (messages.length || pending)
      end.current?.scrollIntoView?.({ behavior: 'smooth', block: 'nearest' })
  }, [messages.length, pending, error])
  function submit() {
    if (!question.trim() || pending || question.trim().length > 2000) return
    const text = question
    setQuestion('')
    void send(text)
  }
  return (
    <div className="assistant-page">
      <PageHeading
        eyebrow="VISIONGUARD"
        title="Asistente IA"
        description="Explora el control de calidad con datos de tus inspecciones."
        action={
          <button
            className="button secondary"
            onClick={() => {
              reset()
              setQuestion('')
              input.current?.focus()
            }}
          >
            <Plus size={17} />
            Nueva conversación
          </button>
        }
      />
      {!messages.length && (
        <>
          <section
            className="panel assistant-overview"
            aria-label="Resumen inteligente de calidad"
          >
            <div className="panel-heading">
              <h2>Resumen de calidad · últimos siete días</h2>
              <button
                className="icon-button"
                aria-label="Actualizar resumen"
                disabled={overview.loading}
                onClick={overview.retry}
              >
                <RefreshCw
                  size={17}
                  className={overview.loading ? 'spin' : ''}
                />
              </button>
            </div>
            {overview.loading && (
              <p role="status">Consultando el resumen de calidad…</p>
            )}
            {overview.error && (
              <div role="alert">
                <p>{overview.error}</p>
                <button className="button secondary" onClick={overview.retry}>
                  Reintentar resumen
                </button>
              </div>
            )}
            {overview.data && (
              <>
                <AssistantResult response={overview.data} compact />
                <small>
                  Calculado: {formatDate(overview.data.generatedAt)}
                </small>
              </>
            )}
          </section>
          <section className="assistant-welcome">
            <div className="assistant-avatar">
              <ShieldCheck size={27} />
            </div>
            <h2>¿En qué puedo ayudarte?</h2>
            <p>
              Consulta inspecciones, analiza defectos y descubre tendencias en
              los datos de VisionGuard.
            </p>
            <div className="assistant-suggestions">
              {suggestions.map((item) => (
                <button
                  key={item}
                  disabled={pending}
                  onClick={() => void send(item)}
                >
                  {item}
                  <ArrowUp size={15} />
                </button>
              ))}
            </div>
          </section>
        </>
      )}
      <div
        className="assistant-conversation"
        role="log"
        aria-label="Conversación con el asistente"
        aria-live="polite"
        aria-relevant="additions"
      >
        {messages.map((message, index) =>
          message.role === 'user' ? (
            <div key={index} className="assistant-user">
              <span className="sr-only">Tú: </span>
              <p>{message.text}</p>
            </div>
          ) : (
            <article key={index} className="assistant-reply">
              <span className="assistant-avatar" aria-label="VisionGuard">
                <ShieldCheck size={20} />
              </span>
              <AssistantResult response={message.response} />
            </article>
          ),
        )}
        {pending && (
          <p className="assistant-processing" role="status">
            <LoaderCircle size={18} className="spin" />
            Consultando las inspecciones…
          </p>
        )}
        <div ref={end} />
      </div>
      {error && (
        <div className="assistant-error" role="alert">
          <p>{error}</p>
          <button
            disabled={pending}
            className="button secondary"
            onClick={() => void retry()}
          >
            Reintentar pregunta
          </button>
        </div>
      )}
      <form
        className="panel assistant-composer"
        onSubmit={(event) => {
          event.preventDefault()
          submit()
        }}
      >
        <label htmlFor="assistant-question" className="sr-only">
          Pregunta al asistente
        </label>
        <textarea
          ref={input}
          id="assistant-question"
          rows={2}
          maxLength={2000}
          value={question}
          onChange={(event) => setQuestion(event.target.value)}
          placeholder="Pregunta sobre tus inspecciones…"
          aria-describedby="assistant-help"
          onKeyDown={(event) => {
            if (
              event.key === 'Enter' &&
              !event.shiftKey &&
              !event.nativeEvent.isComposing
            ) {
              event.preventDefault()
              submit()
            }
          }}
        />
        <div className="assistant-composer-bottom">
          <small id="assistant-help">
            Solo lectura · Enter para enviar · Shift+Enter para nueva línea ·{' '}
            {question.length}/2000
          </small>
          <button
            className="button primary"
            aria-label="Enviar pregunta"
            disabled={pending || !question.trim()}
            type="submit"
          >
            {pending ? (
              <LoaderCircle size={18} className="spin" />
            ) : (
              <ArrowUp size={18} />
            )}
          </button>
        </div>
      </form>
      <p className="assistant-footnote">
        Cifras calculadas en PostgreSQL. Las recomendaciones son orientativas.
        Esta conversación se conserva durante la sesión de React.
      </p>
    </div>
  )
}
