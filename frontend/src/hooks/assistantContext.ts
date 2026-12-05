import { createContext, useContext } from 'react'
import type { AssistantChatMessage } from '../types/assistant'

export interface AssistantSession {
  messages: AssistantChatMessage[]
  pending: boolean
  error: string | null
  send: (question: string) => Promise<void>
  retry: () => Promise<void>
  reset: () => void
}
export const AssistantContext = createContext<AssistantSession | null>(null)
export function useAssistant() {
  const value = useContext(AssistantContext)
  if (!value) throw new Error('Falta el proveedor del asistente.')
  return value
}
