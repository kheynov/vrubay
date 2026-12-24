import { account, history, partyApi } from '../data/requests.ts'
import type { HistoryEntry, ResultEntry, OwnerDevice, VideoPreview } from '../domain/protocol.ts'
import { useEffect, useState } from 'react'
import { api, describe } from '../data/api.ts'

function useResource<T>(path: string, live: boolean, refreshKey?: string) {
  const [result, set] = useState<{ path: string; data?: T; error?: string }>()
  const [refresh, setRefresh] = useState(0)
  useEffect(() => {
    if (!live) return
    let active = true
    api<T>(path).then(data => { if (active) set({ path, data }) })
      .catch(error => { if (active) set({ path, error: describe(error) }) })
    return () => { active = false }
  }, [path, refresh, live, refreshKey])
  const retry = () => { set(undefined); setRefresh(n => n + 1) }
  const current = result?.path === path ? result : null
  const placeholder = current?.error ? <div className="empty" role="alert">{current.error}
      <button className="link" onClick={retry}>Повторить</button></div> :
    <div className="skeleton block" role="status" aria-label="Загрузка" />
  return { data: current?.data, retry, placeholder }
}

export const useDevices = (live: boolean) => useResource<OwnerDevice[]>(account.devices, live)
export const useArchive = (live: boolean, key?: string) => useResource<HistoryEntry[]>(history.archive, live, key)
export const useRecent = (id: string, live: boolean, key?: string) => useResource<ResultEntry[]>(history.recent(id), live, key)
export const useResults = (id: string, live: boolean) => useResource<ResultEntry[]>(history.results(id), live)

export function usePreview(id: string, signedIn: boolean) {
  const [info, setInfo] = useState<VideoPreview | null>()
  useEffect(() => {
    if (!signedIn) return
    let active = true
    partyApi.preview(id).then(value => {
      if (active) setInfo(value)
    }).catch(() => { if (active) setInfo(null) })
    return () => { active = false }
  }, [id, signedIn])
  return info
}
