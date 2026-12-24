import { youtubeUrl } from '../../domain/links.ts'
import { useRef } from 'react'
import { PendingOrder } from '../../domain/party.ts'
import type { Party, QueueItem, ResultEntry } from '../../domain/protocol.ts'
import type { HistoryModel } from '../../application/useParty.ts'
import { Caption, Cover, Icon } from '../../ui/components.tsx'
import { useRecent } from '../../application/queries.tsx'
import { titleOf } from '../../domain/video.ts'

const time = new Intl.DateTimeFormat('ru', { hour: '2-digit', minute: '2-digit' })
const outcomes: Record<ResultEntry['outcome'], string> = {
  ENDED: 'Проигран', FAILED: 'Недоступен', SKIPPED: 'Пропущен',
  REMOVED: 'Удалён', INTERRUPTED: 'Прерван', CANCELLED: 'Отменён',
}

function Tracks({ room, entries, current }: { room: HistoryModel; entries: ResultEntry[]; current?: QueueItem }) {
  const pending = useRef(new PendingOrder())
  const active = room.party
  function again(item: QueueItem) {
    if (!active || !room.live) return
    room.add(pending.current.forLink(active.id, youtubeUrl(item.videoId, item.isLive)), () => pending.current.clear())
  }
  function row(item: QueueItem, label: string) {
    return <li key={item.id} className="row">
      <Cover id={item.videoId} />
      <div className="detail">
        <Caption item={item} mine={item.author.id === room.user!.profile.id} />
        <small>{label}</small>
      </div>
      <button className="again" aria-label={'Повторить: ' + titleOf(item)} onClick={() => again(item)}
        disabled={!room.live || !active || room.busy}><Icon name="repeat" />Повторить</button>
    </li>
  }
  return <ol className="tracks">
    {current && row(current, 'Текущий клип')}
    {entries.map(({ item, outcome, at }) => row(item, time.format(at) + ' · ' + outcomes[outcome]))}
  </ol>
}

function Recent({ room, party }: { room: HistoryModel; party: Party }) {
  const current = party.current?.item
  // Only a switch to another order (including a repeat of the same video)
  // or an empty player can add a result. Position ticks don't fetch history.
  const { data, placeholder } = useRecent(party.id, room.live, current?.id)
  return <>
    <p>История очищается после 24 часов бездействия.</p>
    {!data ? placeholder : !current && !data.length ?
      <p className="empty">Здесь появятся клипы, которые играли на ТВ.</p> : <>
        <p>«Повторить» {current || party.queue.length ? 'добавит клип в конец очереди.' :
          room.tvOnline ? 'сразу запустит клип на ТВ.' : 'добавит клип в очередь.'}</p>
        <Tracks room={room} entries={data} current={current} />
      </>}
  </>
}

export function HistoryPage({ room }: { room: HistoryModel }) {
  return <section className="subpage">
    <h1>История</h1>
    {room.party && <Recent room={room} party={room.party} />}
  </section>
}
