import { useEffect, useRef, useState } from 'react'
import { partyApi } from '../../data/requests.ts'
import type { Control, Playback } from '../../domain/protocol.ts'
import type { Room } from '../../application/useParty.ts'
import { Icon, Cover, Caption, clock } from '../../ui/components.tsx'
import { imageUrl } from '../../domain/video.ts'

const states = { PLAYING: 'На телевизоре', LOADING: 'Загрузка', BLOCKED: 'Нужен запуск на ТВ', OFFLINE: 'ТВ не в сети', PAUSED: 'На паузе' }

export function Now({ room, current }: { room: Room; current: Playback }) {
  const party = room.snapshot!.party!
  const [preview, setPreview] = useState<number>()
  const moving = useRef(false)
  const duration = current.durationMs || 0
  const pause = current.reported === 'PLAYING' || (current.reported === 'LOADING' && current.desired === 'PLAY')
  const connected = room.live && room.snapshot!.tvOnline
  const disabled = room.busy || !connected
  const position = preview ?? room.snapshot?.pendingSeek?.targetMs ?? current.positionMs

  useEffect(() => {
    if (!connected || current.reported === 'BLOCKED') {
      moving.current = false
      setPreview(undefined)
    }
  }, [connected, current.reported])

  function control(action: Exclude<Control, 'SEEK'>) {
    void room.run(async () => {
      await partyApi.control(party.id, current, action)
    })
  }
  function cancelDrag() {
    moving.current = false
    setPreview(undefined)
  }
  function commit(ms: number) {
    cancelDrag()
    void room.seek(ms)
  }
  const fullscreen = room.snapshot!.fullscreen
  const displayLabel = fullscreen ? 'Показать очередь' : 'На полный экран'
  return <section className={'card playing ' + current.reported.toLowerCase() + '-state'}>
    <div className="ambient" style={{ backgroundImage: 'url(' + imageUrl(current.item.videoId) + ')' }}/>
    <div className="eyebrow">
      <span className="wave"><i /><i /><i /></span>{states[current.reported]}
      {fullscreen != null && <button className="tv-display" type="button" aria-label={displayLabel}
        disabled={disabled || current.reported === 'BLOCKED'}
        onClick={() => control(fullscreen ? 'SHOW_QUEUE' : 'FULLSCREEN')}>
        <Icon name={fullscreen ? 'collapse' : 'expand'} />{displayLabel}
      </button>}
    </div>
    <div className="row"><Cover id={current.item.videoId} eager />
      <Caption item={current.item} mine={current.item.author.id === room.user!.profile.id} /></div>
    <input type="range" className="scrubber" min={0} max={duration || 1} step={1}
      value={duration ? Math.min(duration, position) : 0}
      disabled={!duration || disabled} aria-label="Перемотка" aria-valuetext={clock(position)}
      style={{ backgroundSize: (duration ? Math.min(100, position * 100 / duration) : 0) + '% 4px' }}
      onPointerDown={e => {
        // Let the native range handle capture; explicit capture blocks dragging in WebKit.
        moving.current = true
        setPreview(e.currentTarget.valueAsNumber)
      }}
      onChange={e => {
        if (moving.current) setPreview(e.currentTarget.valueAsNumber)
        else commit(e.currentTarget.valueAsNumber)
      }}
      onKeyDown={e => {
        if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
          e.preventDefault()
          commit(position + (e.key === 'ArrowLeft' ? -5000 : 5000))
        }
      }}
      onPointerCancel={cancelDrag}
      onPointerUp={e => {
        if (!moving.current) return
        if (!disabled) commit(e.currentTarget.valueAsNumber)
        else cancelDrag()
      }} />
    <div className="timecode"><time>{clock(position)}</time><time>{duration ? clock(duration) : '–:––'}</time></div>
    <fieldset className="transport" disabled={disabled}>
      <button aria-label="Сначала" title="Сначала" onClick={() => commit(0)}><Icon name="restart" /></button>
      <button aria-label="Назад на 10 секунд" onClick={() => commit(position - 10000)}>−10</button>
      <button className="toggle" aria-label={pause ? 'Пауза' : 'Продолжить'} onClick={() => control(pause ? 'PAUSE' : 'PLAY')}>
        <Icon name={pause ? 'pause' : 'play'} /></button>
      <button aria-label="Вперёд на 10 секунд" onClick={() => commit(position + 10000)}>+10</button>
      <button aria-label="Следующий клип" onClick={() => control('SKIP')}><Icon name="skip" /></button>
    </fieldset>
  </section>
}
