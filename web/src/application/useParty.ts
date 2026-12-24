import { notifyPlaying } from '../platform/notifications.ts'
import { useEffect, useRef, useState } from 'react'
import { partyApi } from '../data/requests.ts'
import { ApiError, describe } from '../data/api.ts'
import { applyEvent, clearSeek, type LiveSnapshot } from '../domain/party.ts'
import { subscribe } from '../data/connection.ts'
import { titleOf } from '../domain/video.ts'
import type { Ack, AddRequest, Identity } from '../domain/protocol.ts'

export function useParty() {
  const [user, setUser] = useState<Identity | null>()
  const [snapshot, setSnapshot] = useState<LiveSnapshot | null>(null)
  const [live, setLive] = useState(false)
  const [notice, setNotice] = useState('')
  const [unreachable, setUnreachable] = useState(!navigator.onLine)
  const [undo, setUndo] = useState<Ack>()
  const lastStarted = useRef<string | null>(null)
  const [generation, setGeneration] = useState(0)
  const reconnect = () => setGeneration(value => value + 1)

  useEffect(() => subscribe({
    setLive, setUnreachable, reconnect,
    onIdentity: setUser,
    onVersionMismatch: () => setNotice('Версия сервера изменилась. Обновите страницу.'),
    onLoggedOut() {
      setUnreachable(false)
      lastStarted.current = null
      setUser(null)
      setLive(false)
      setSnapshot(null)
    },
    onEvent(event, me) {
      if (event.type === 'PartySnapshot') {
        const current = event.snapshot.party?.current
        if (current?.reported === 'PLAYING' && current.item.id !== lastStarted.current) {
          lastStarted.current = current.item.id
          if (current.item.author.id === me.profile.id) {
            setNotice('Играет твой клип · ' + titleOf(current.item))
            notifyPlaying(titleOf(current.item))
          }
        }
      }
      if (event.type === 'PartyFinished') setNotice('Вечеринка завершена.')
      if (event.type === 'RequestFailed') setNotice('Ваш клип недоступен на ТВ. Попробуйте другую ссылку.')
      setSnapshot(prev => applyEvent(prev, event))
    },
  }), [generation])

  useEffect(() => {
    if (!notice) return
    const id = setTimeout(() => setNotice(''), 5500)
    return () => clearTimeout(id)
  }, [notice])

  useEffect(() => {
    if (!undo) return
    const id = setTimeout(() => setUndo(undefined), 7000)
    return () => clearTimeout(id)
  }, [undo])

  const pending = snapshot?.pendingSeek
  useEffect(() => {
    if (!pending) return
    const clear = () => setSnapshot(prev => clearSeek(prev, pending))
    if (!live) { clear(); return }
    // Old position ticks keep the same pending object and must not extend its deadline.
    const timer = setTimeout(clear, 6000)
    return () => clearTimeout(timer)
  }, [live, pending])

  const [busy, setBusy] = useState(false)
  const running = useRef(false)
  async function run(action: () => Promise<void>) {
    if (running.current) return
    running.current = true
    setUndo(undefined)
    setBusy(true)
    setNotice('')
    try { await action() }
    catch (error) {
      if (error instanceof ApiError && error.status === 401) reconnect()
      setNotice(describe(error))
    } finally { running.current = false; setBusy(false) }
  }
  const party = snapshot?.party
  // Seeks never take the general action lock. The ordered WebSocket stream wins over HTTP timing.
  async function seek(ms: number) {
    const current = party?.current
    if (!current || !live || !snapshot?.tvOnline) return
    const targetMs = Math.max(0, Math.min(ms, current.durationMs || 86400000))
    const request = { commandId: crypto.randomUUID(), fromMs: current.positionMs, targetMs }
    setSnapshot(prev => prev?.party?.current?.attemptId === current.attemptId
      ? { ...prev, pendingSeek: request } : prev)
    try {
      await partyApi.control(party.id, current, 'SEEK', targetMs, request.commandId)
    } catch (error) {
      setSnapshot(prev => clearSeek(prev, request))
      if (error instanceof ApiError && error.status === 401) reconnect()
      setNotice(describe(error))
    }
  }

  const canUndo = undo && party?.id === undo.partyId && party.queue.some(item => item.id === undo.itemId)
  function undoOrder() {
    if (canUndo && undo) void run(async () => {
      await partyApi.remove(undo.partyId, undo.itemId)
      setNotice('Заказ отменён')
    })
  }
  async function enqueue(input: AddRequest) {
    if (!party || !live) throw new ApiError(409, 'party_closed')
    const ack = await partyApi.enqueue(party.id, input)
    setUndo(ack)
    setNotice('Клип добавлен')
  }
  return { user, snapshot, live, unreachable, notice, setNotice, reconnect, busy, run,
    enqueue, undoOrder, canUndo, seek }
}
export type Room = ReturnType<typeof useParty>
