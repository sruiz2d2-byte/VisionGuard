import { useEffect, useMemo, useSyncExternalStore } from 'react'
import { DecisionConflictError, decisionsApi } from '../services/api'
import type { DecisionLookup } from '../types/decision'
import { isDecisionLookup, isTerminal } from '../utils/decisions'

interface DecisionState {
  data: DecisionLookup | null
  loading: boolean
  syncing: boolean
  submitting: boolean
  uncertain: boolean
  remainingMs: number | null
  error: string | null
  notice: string | null
}

// Una sesión por UUID: serializa GET/POST y descarta respuestas después del desmontaje.
class DecisionSession {
  private state: DecisionState = {
    data: null,
    loading: true,
    syncing: false,
    submitting: false,
    uncertain: false,
    remainingMs: null,
    error: null,
    notice: null,
  }
  private listeners = new Set<() => void>()
  private active = false
  private version = 0
  private busy = false
  private controller: AbortController | null = null
  private timer: number | undefined
  private expiryTimer: number | undefined
  private lastPoll = 0
  private zeroChecked = false
  private queuedExpiry = false
  private anchor: {
    server: number
    monotonic: number
    deadline: number
  } | null = null

  private id: string
  constructor(id: string) {
    this.id = id
  }
  subscribe = (listener: () => void) => {
    this.listeners.add(listener)
    return () => {
      this.listeners.delete(listener)
    }
  }
  getSnapshot = () => this.state
  private patch(update: Partial<DecisionState>) {
    this.state = { ...this.state, ...update }
    this.listeners.forEach((listener) => listener())
  }
  private remaining() {
    return this.anchor
      ? Math.max(
          0,
          this.anchor.deadline -
            this.anchor.server -
            (performance.now() - this.anchor.monotonic),
        )
      : null
  }
  private terminal() {
    return isTerminal(this.state.data?.decision?.status)
  }
  private current(version: number) {
    return this.active && this.version === version
  }
  private apply(data: DecisionLookup, started: number) {
    if (
      !isDecisionLookup(data) ||
      (data.decision && data.decision.inspectionId !== this.id)
    )
      throw new Error('El servidor devolvió un estado de decisión no válido.')
    const previous = this.state.data
    if (
      previous &&
      (Date.parse(data.serverNow) < Date.parse(previous.serverNow) ||
        (isTerminal(previous.decision?.status) &&
          data.decision?.status !== previous.decision?.status))
    )
      throw new Error(
        'Se descartó una respuesta anterior. Actualiza el estado antes de decidir.',
      )
    const now = performance.now()
    const estimatedServer = this.anchor
      ? this.anchor.server + Math.max(0, now - this.anchor.monotonic)
      : 0
    this.anchor =
      data.decision?.status === 'PENDING' && data.decision.deadlineAt
        ? {
            deadline: Date.parse(data.decision.deadlineAt),
            server: Math.max(
              estimatedServer,
              Date.parse(data.serverNow) + Math.max(0, now - started),
            ),
            monotonic: now,
          }
        : null
    this.patch({
      data,
      remainingMs: this.remaining(),
      uncertain: false,
      error: null,
      loading: false,
    })
    window.clearTimeout(this.expiryTimer)
    const remaining = this.remaining()
    if (remaining !== null) {
      if (remaining > 0) this.zeroChecked = false
      this.expiryTimer = window.setTimeout(this.tick, remaining)
    }
    if (this.terminal() || data.availability !== 'REGISTERED')
      window.clearInterval(this.timer)
  }
  private focus = () => {
    if (document.visibilityState !== 'hidden') void this.refresh()
  }
  private tick = () => {
    if (!this.active || this.terminal()) return
    const remainingMs = this.remaining()
    this.patch({ remainingMs })
    if (remainingMs === 0 && !this.zeroChecked) {
      this.zeroChecked = true
      if (this.busy) this.queuedExpiry = true
      else void this.refresh()
    } else if (performance.now() - this.lastPoll >= 5000) void this.refresh()
  }
  start() {
    this.active = true
    const version = ++this.version
    this.lastPoll = performance.now()
    this.timer = window.setInterval(this.tick, 1000)
    window.addEventListener('focus', this.focus)
    document.addEventListener('visibilitychange', this.focus)
    void Promise.resolve().then(() => {
      if (this.current(version)) void this.refresh()
    })
  }
  stop() {
    this.active = false
    ++this.version
    this.controller?.abort()
    this.busy = false
    window.clearInterval(this.timer)
    window.clearTimeout(this.expiryTimer)
    window.removeEventListener('focus', this.focus)
    document.removeEventListener('visibilitychange', this.focus)
  }
  private release(version: number) {
    if (!this.current(version)) return
    this.busy = false
    this.controller = null
    this.patch({ loading: false, syncing: false, submitting: false })
    if (this.queuedExpiry && !this.terminal()) {
      this.queuedExpiry = false
      void this.refresh()
    }
  }
  refresh = async () => {
    if (!this.active || this.busy || this.terminal()) return
    this.busy = true
    const version = ++this.version
    const controller = new AbortController()
    this.controller = controller
    const started = performance.now()
    this.lastPoll = started
    this.patch({ syncing: true })
    try {
      const data = await decisionsApi.get(this.id, controller.signal)
      if (this.current(version)) this.apply(data, started)
    } catch (failure) {
      if (this.current(version))
        this.patch({
          error:
            failure instanceof Error
              ? failure.message
              : 'No se pudo consultar la decisión.',
        })
    } finally {
      this.release(version)
    }
  }
  decide = async (status: 'ACCEPTED' | 'REJECTED') => {
    if (
      !this.active ||
      this.busy ||
      this.state.uncertain ||
      this.state.error ||
      this.state.data?.decision?.status !== 'PENDING'
    )
      return
    if (this.remaining() === 0) {
      this.patch({ remainingMs: 0 })
      await this.refresh()
      return
    }
    this.busy = true
    const version = ++this.version
    const controller = new AbortController()
    this.controller = controller
    const started = performance.now()
    this.patch({ submitting: true, notice: null, error: null })
    let reconcile = false
    try {
      const data = await decisionsApi.decide(this.id, status, controller.signal)
      if (this.current(version)) this.apply(data, started)
    } catch (failure) {
      if (!this.current(version)) return
      if (failure instanceof DecisionConflictError) {
        try {
          this.apply(failure.current, started)
          this.patch({
            notice:
              'La decisión ya no está disponible o venció el plazo. Se muestra el estado del servidor.',
          })
        } catch {
          reconcile = true
        }
      } else reconcile = true
      if (reconcile)
        this.patch({
          uncertain: true,
          error:
            'No se pudo confirmar la acción. Consultando el estado antes de permitir otro intento.',
        })
    } finally {
      this.release(version)
    }
    if (reconcile && this.current(version)) await this.refresh()
  }
}

export function useInspectionDecision(id: string) {
  const session = useMemo(() => new DecisionSession(id), [id])
  const state = useSyncExternalStore(session.subscribe, session.getSnapshot)
  useEffect(() => {
    session.start()
    return () => session.stop()
  }, [session])
  return { ...state, refresh: session.refresh, decide: session.decide }
}
