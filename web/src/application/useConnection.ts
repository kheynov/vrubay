import { useEffect, useRef, useState } from 'react'
import { subscribe } from '../data/connection.ts'
import { applyEvent, type LiveSnapshot } from '../domain/party.ts'
import type { Identity } from '../domain/protocol.ts'
import { titleOf } from '../domain/video.ts'
import { notifyPlaying } from '../platform/notifications.ts'

export function useConnection(setNotice: (text: string) => void) {
  const [user, setUser] = useState<Identity | null>()
  const [snapshot, setSnapshot] = useState<LiveSnapshot | null>(null)
  const [live, setLive] = useState(false)
  const [unreachable, setUnreachable] = useState(!navigator.onLine)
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
  }), [generation, setNotice])


  useEffect(() => {
    if (!live) setSnapshot(prev => prev?.pendingSeek ? { ...prev, pendingSeek: undefined } : prev)
  }, [live])

  return { user, snapshot, setSnapshot, live, unreachable, reconnect }
}
