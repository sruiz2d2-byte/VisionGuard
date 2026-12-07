import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import type {
  AssistantChatMessage,
  AssistantContext as QueryContext,
  AssistantRequest,
} from '../types/assistant'
import { AssistantContext } from '../hooks/assistantContext'
import { assistantApi } from '../services/assistantApi'

// Memory only, above routes. Reloading or closing React discards the conversation.
export function AssistantProvider({ children }: { children: ReactNode }) {
  const [messages, setMessages] = useState<AssistantChatMessage[]>([])
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const context = useRef<QueryContext | null>(null)
  const active = useRef<AbortController | null>(null)
  const timeout = useRef<number | null>(null)
  const failed = useRef<AssistantRequest | null>(null)
  useEffect(
    () => () => {
      active.current?.abort()
      active.current = null
      if (timeout.current !== null) window.clearTimeout(timeout.current)
    },
    [],
  )

  async function execute(body: AssistantRequest) {
    if (active.current) return
    const controller = new AbortController()
    active.current = controller
    setPending(true)
    setError(null)
    const timer = window.setTimeout(() => controller.abort(), 150000)
    timeout.current = timer
    try {
      const response = await assistantApi.query(body, controller.signal)
      if (active.current !== controller) return
      context.current = response.context
      failed.current = null
      setMessages((list) =>
        [...list, { role: 'assistant' as const, response }].slice(-60),
      )
    } catch (cause) {
      if (active.current !== controller) return
      failed.current = body
      setError(
        controller.signal.aborted
          ? 'La consulta completa superó el tiempo de espera de la aplicación. Puedes reintentar.'
          : cause instanceof Error
            ? cause.message
            : 'No se pudo completar la consulta.',
      )
    } finally {
      window.clearTimeout(timer)
      if (active.current === controller) {
        active.current = null
        timeout.current = null
        setPending(false)
      }
    }
  }
  async function send(question: string) {
    const text = question.trim()
    if (active.current || !text || text.length > 2000) return
    const body: AssistantRequest = { question: text, context: context.current }
    setMessages((list) => [...list, { role: 'user' as const, text }].slice(-59))
    await execute(body)
  }
  async function retry() {
    if (failed.current) await execute(failed.current)
  }
  function reset() {
    active.current?.abort()
    if (timeout.current !== null) window.clearTimeout(timeout.current)
    timeout.current = null
    active.current = null
    context.current = null
    failed.current = null
    setMessages([])
    setError(null)
    setPending(false)
  }
  return (
    <AssistantContext.Provider
      value={{ messages, pending, error, send, retry, reset }}
    >
      {children}
    </AssistantContext.Provider>
  )
}
