import { PROTOCOL_VERSION } from '../domain/protocol.ts'
import { api, ApiError } from './api.ts'
import type { GuestEvent, Identity } from '../domain/protocol.ts'

type Handlers = {
  onIdentity: (user: Identity) => void
  onEvent: (event: GuestEvent, user: Identity) => void
  onLoggedOut: () => void
  onVersionMismatch: () => void
  setLive: (value: boolean) => void
  setUnreachable: (value: boolean) => void
  reconnect: () => void
}

export function subscribe({
  onIdentity, onEvent, onLoggedOut, onVersionMismatch, setLive, setUnreachable, reconnect,
}: Handlers) {
  let closed = false
  let socket: WebSocket | undefined
  let wait = 800
  let timer: ReturnType<typeof setTimeout> | undefined
  function retry() {
    if (closed) return
    setLive(false)
    setUnreachable(true)
    clearTimeout(timer)
    timer = setTimeout(connect, wait)
    wait = Math.min(wait * 2, 15000)
  }
  async function connect() {
    try {
      const me = await api<Identity>('/sessions/me')
      if (closed) return
      onIdentity(me)
      const ws = new WebSocket(location.origin.replace(/^http/, 'ws') + '/ws?version=' + PROTOCOL_VERSION)
      socket = ws
      ws.onclose = ({ code, reason }) => {
        if (closed) return
        if (code === 1002 && reason === 'protocol_version') {
          setLive(false)
          onVersionMismatch()
        } else retry()
      }
      ws.onmessage = ({ data }) => {
        if (closed) return
        let event: GuestEvent
        try { event = JSON.parse(data) } catch { ws.close(); return }
        if (event.type === 'PartySnapshot') {
          if (event.snapshot.version !== PROTOCOL_VERSION) {
            onVersionMismatch()
            ws.onclose = null
            setLive(false)
            ws.close()
            return
          }
          setLive(true)
          setUnreachable(false)
          wait = 800
        }
        onEvent(event, me)
      }
    } catch (error) {
      if (closed) return
      if (error instanceof ApiError && error.status === 401) {
        onLoggedOut()
      } else retry()
    }
  }
  setLive(false)
  void connect()
  const resume = () => { if (!document.hidden) reconnect() }
  const offline = () => { setUnreachable(true); setLive(false); socket?.close() }
  window.addEventListener('online', resume)
  window.addEventListener('offline', offline)
  document.addEventListener('visibilitychange', resume)
  return () => {
    closed = true
    clearTimeout(timer)
    socket?.close()
    window.removeEventListener('online', resume)
    window.removeEventListener('offline', offline)
    document.removeEventListener('visibilitychange', resume)
  }
}
