import { useEffect, useRef, useState, type ReactNode } from 'react'
import { imageUrl, videoUrl, titleOf } from '../domain/video.ts'
import type { QueueItem } from '../domain/protocol.ts'

const paths = {
  restart: 'M19 5v14L8 12zM5 5v14',
  play: 'M6 4v16l13-8z', pause: 'M8 5v14M16 5v14', skip: 'M5 5v14l11-7zM19 5v14',
  plus: 'M12 5v14M5 12h14', close: 'M6 6l12 12M18 6L6 18', arrow: 'M5 12h14m-7-7 7 7-7 7',
  more: 'M5 12h.2M12 12h.2M19 12h.2', drag: 'M8 6h.1M16 6h.1M8 12h.1M16 12h.1M8 18h.1M16 18h.1',
  expand: 'M9 4H4v5m11-5h5v5M4 15v5h5m6 0h5v-5',
  collapse: 'M4 9h5V4m6 0v5h5M4 15h5v5m6 0v-5h5',
  party: 'M3 9v6M7.5 4v16M12 7v10M16.5 3v18M21 10v4',
  profile: 'M16 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0M4 21a8 7 0 0 1 16 0',
  repeat: 'M3 11a9 9 0 1 1 2.4 7M3 4v7h7',
  history: 'M3 5v5h5M3 10a9 9 0 1 1 1 7M12 7v5l3 2',
  paste: 'M9 5H5v16h14V5h-4M9 3h6v4H9zM9 12h6M9 16h4',
  random: 'M3 5h4c4 0 6 14 10 14h4m-3-3 3 3-3 3M3 19h4q1 0 3-3m4-8q2-3 3-3h4m-3-3 3 3-3 3',
  back: 'M20 12H4m7-7-7 7 7 7', right: 'M9 5l7 7-7 7',
}
export function Icon({ name }: { name: keyof typeof paths }) {
  return <svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true" fill="none"
    stroke="currentColor" strokeWidth={['pause','more','drag'].includes(name) ? 3.2 : 2}
    strokeLinecap="round" strokeLinejoin="round">
    <path d={paths[name]} fill={name === 'play' || name === 'skip' || name === 'restart' ? 'currentColor' : 'none'} />
  </svg>
}

export function Vinyl() { return <div className="disc" aria-hidden="true"><i /></div> }
export function Cover({ id, eager = false }: { id: string; eager?: boolean }) {
  const [status, set] = useState('loading')
  return <div className={'cover ' + status}>
    <img loading={eager ? 'eager' : 'lazy'} src={imageUrl(id)} alt="" referrerPolicy="no-referrer"
      onLoad={() => set('ready')} onError={() => set('broken')} />
  </div>
}

export function Caption({ item, mine, extra }: { item: QueueItem; mine?: boolean; extra?: string }) {
  return <div className="caption">
    <a target="_blank" rel="noreferrer" href={videoUrl(item.videoId)}>{titleOf(item)}</a>
    <p>{item.isLive && <span className="live-badge">LIVE</span>}{item.author.emoji} {item.author.name}{mine && <strong> · Ты</strong>}{extra && ' · ' + extra}</p>
  </div>
}

export function Sheet({ title, close, children }: { title: string; close: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = ref.current!
    dialog.showModal()
    return () => dialog.close()
  }, [])
  return <dialog ref={ref} aria-label={title} className="sheet" onCancel={close}
    onClick={e => { if (e.target === e.currentTarget) close() }}>
    <div><div className="row"><h2>{title}</h2>
      <button aria-label="Закрыть" onClick={close}><Icon name="close" /></button></div>
      {children}
    </div>
  </dialog>
}

export type Confirmation = { title: string; body: string; label: string; accept: () => void }
export function Confirm({ action, close }: { action: Confirmation; close: () => void }) {
  return <Sheet title={action.title} close={close}>
    <p>{action.body}</p>
    <button className="primary destructive" onClick={() => { close(); action.accept() }}>{action.label}</button>
    <button className="link" onClick={close}>Отмена</button>
  </Sheet>
}

export function clock(ms: number) {
  const s = Math.floor(ms / 1000)
  const pad = (n: number) => String(n).padStart(2, '0')
  return (s >= 3600 ? Math.floor(s / 3600) + ':' + pad(Math.floor(s / 60) % 60) : Math.floor(s / 60)) + ':' + pad(s % 60)
}
