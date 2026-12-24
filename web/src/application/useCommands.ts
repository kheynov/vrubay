import { useRef, useState } from 'react'
import { newCommandId } from '../platform/commandId.ts'
import { account, partyApi } from '../data/requests.ts'
import { ApiError, describe } from '../data/api.ts'
import { clearSeek } from '../domain/party.ts'
import type { AddRequest, Control, Party, QueueEdit } from '../domain/protocol.ts'
import type { useFeedback } from './useFeedback.ts'
import type { useConnection } from './useConnection.ts'

export function useCommands(
  { snapshot, setSnapshot, live, reconnect }: ReturnType<typeof useConnection>,
  { setNotice, undo, setUndo }: ReturnType<typeof useFeedback>,
) {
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
    if (!current || current.item.isLive || !live || !snapshot?.tvOnline) return
    const targetMs = Math.max(0, Math.min(ms, current.durationMs || 86400000))
    const request = { commandId: newCommandId(), targetMs }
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
    if (canUndo && undo?.itemId) {
      const { partyId, itemId } = undo
      void run(async () => {
        await partyApi.remove(partyId, itemId)
        setNotice('Заказ отменён')
      })
    }
  }
  async function enqueue(input: AddRequest) {
    if (!party || !live) throw new ApiError(409, 'party_closed')
    const ack = await partyApi.enqueue(party.id, input)
    setUndo(ack)
    setNotice('Клип добавлен')
  }

  function control(action: Exclude<Control, 'SEEK'>) {
    const current = party?.current
    if (current) void run(async () => { await partyApi.control(party.id, current, action) })
  }
  function edit(list: Party, action: QueueEdit, id?: string, index?: number) {
    void run(async () => { await partyApi.edit(list, action, id, index) })
  }
  function remove(partyId: string, id: string) {
    void run(async () => {
      await partyApi.remove(partyId, id)
      setNotice('Заказ удалён')
    })
  }
  function finish(partyId: string) {
    void run(async () => { await partyApi.finish(partyId) })
  }
  function add(input: AddRequest, onSuccess: () => void) {
    void run(async () => {
      await enqueue(input)
      onSuccess()
    })
  }
  function saveProfile(editing: boolean, name: string, emoji: string) {
    void run(async () => {
      await account.save(editing, name, emoji)
      if (editing) setNotice('Профиль обновлён')
      reconnect()
    })
  }
  function logout(done: () => void) {
    void run(async () => { await account.logout(); done() })
  }
  function unpair(id: string, refresh: () => void) {
    void run(async () => {
      await account.unpair(id)
      refresh()
      setNotice('Устройство отвязано')
    })
  }
  return { busy, control, seek, edit, remove, finish, add, saveProfile, logout, unpair, canUndo, undoOrder }
}
