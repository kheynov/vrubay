import { Timeline } from './Timeline.tsx'
import type { Control, Playback } from '../../domain/protocol.ts'
import type { PartyPageModel } from '../../application/useParty.ts'
import { Icon, Cover, Caption } from '../../ui/components.tsx'
import { imageUrl } from '../../domain/video.ts'

const states = { PLAYING: 'На телевизоре', LOADING: 'Загрузка', BLOCKED: 'Нужен запуск на ТВ', OFFLINE: 'ТВ не в сети', PAUSED: 'На паузе' }

type Props = PartyPageModel['playback'] & { current: Playback }

export function Now({ current, profileId, connected, busy, pendingMs, fullscreen, captions, control, seek }: Props) {
  const disabled = busy || !connected
  const position = pendingMs ?? current.positionMs
  const pause = current.reported === 'PLAYING' || (current.reported === 'LOADING' && current.desired === 'PLAY')
  const captionLabel = captions === 'ON' ? 'Выключить субтитры' :
    captions === 'OFF' ? 'Включить субтитры' : 'Субтитры недоступны'
  const displayLabel = fullscreen ? 'Показать очередь' : 'На полный экран'
  return <section className={'card playing ' + current.reported.toLowerCase() + '-state'}>
    <div className="ambient" style={{ backgroundImage: 'url(' + imageUrl(current.item.videoId) + ')' }}/>
    <div className="eyebrow">
      <span className="wave"><i /><i /><i /></span>{states[current.reported]}
      <div className="tv-actions">
        {captions != null && <button className="tv-display cc" type="button" aria-label={captionLabel}
          title={captionLabel} aria-pressed={captions === 'ON'} disabled={disabled || captions === 'UNAVAILABLE'}
          onClick={() => control(captions === 'ON' ? 'CAPTIONS_OFF' : 'CAPTIONS_ON')}>CC</button>}
        {fullscreen != null && <button className="tv-display" type="button" aria-label={displayLabel}
          title={displayLabel} disabled={disabled || current.reported === 'BLOCKED'}
          onClick={() => control(fullscreen ? 'SHOW_QUEUE' : 'FULLSCREEN')}>
          <Icon name={fullscreen ? 'collapse' : 'expand'} /><span>{displayLabel}</span>
        </button>}
      </div>
    </div>
    <div className="row"><Cover id={current.item.videoId} eager />
      <Caption item={current.item} mine={current.item.author.id === profileId} /></div>
    {!current.item.isLive && <Timeline duration={current.durationMs ?? 0}
      disabled={disabled || current.reported === 'BLOCKED'} confirmed={position} seek={seek} />}
    <Transport isLive={current.item.isLive} disabled={disabled} pause={pause} position={position}
      seek={seek} control={control} />
  </section>
}

type TransportProps = {
  isLive: boolean
  disabled: boolean
  pause: boolean
  position: number
  control: (action: Exclude<Control, 'SEEK'>) => void
  seek: (position: number) => void
}

function Transport({ isLive, disabled, pause, position, control, seek }: TransportProps) {
  return <fieldset className={isLive ? 'transport live' : 'transport'} disabled={disabled}>
      {!isLive && <>
        <button aria-label="Сначала" title="Сначала" onClick={() => seek(0)}><Icon name="restart" /></button>
        <button aria-label="Назад на 10 секунд" onClick={() => seek(position - 10000)}>−10</button>
      </>}
      <button className="toggle" aria-label={pause ? 'Пауза' : 'Продолжить'} onClick={() => control(pause ? 'PAUSE' : 'PLAY')}>
        <Icon name={pause ? 'pause' : 'play'} /></button>
      {!isLive && <button aria-label="Вперёд на 10 секунд" onClick={() => seek(position + 10000)}>+10</button>}
      <button aria-label="Следующий клип" onClick={() => control('SKIP')}><Icon name="skip" /></button>
    </fieldset>
}
