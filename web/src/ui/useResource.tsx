import { useEffect, useState } from 'react'
import { api, describe } from '../data/api.ts'

export function useResource<T>(path: string, live: boolean, refreshKey?: string) {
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
