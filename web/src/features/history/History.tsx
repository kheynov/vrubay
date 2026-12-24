import { useMemo, useRef } from 'react'
import { PendingOrder } from '../../domain/party.ts'
import type { HistoryEntry, Party, QueueItem, ResultEntry } from '../../domain/protocol.ts'
import type { Room } from '../../application/useParty.ts'
import { Caption, Cover, Icon } from '../../ui/components.tsx'
import { history as historyApi } from '../../data/requests.ts'
import { useResource } from '../../ui/useResource.tsx'
import { videoUrl, titleOf } from '../../domain/video.ts'

const date = new Intl.DateTimeFormat('ru', { day: 'numeric', month: 'long', year: 'numeric' })
const time = new Intl.DateTimeFormat('ru', { hour: '2-digit', minute: '2-digit' })
const outcomes: Record<ResultEntry['outcome'], string> = {
  ENDED: 'Проигран', FAILED: 'Недоступен', SKIPPED: 'Пропущен',
  REMOVED: 'Удалён', INTERRUPTED: 'Прерван', CANCELLED: 'Отменён',
}

function duration(entry: HistoryEntry) {
  const minutes = Math.floor((entry.endedAt - entry.startedAt) / 60000)
  return (minutes >= 60 ? Math.floor(minutes / 60) + ' ч ' : '') +
    (minutes === 0 ? '< 1 мин' : minutes % 60 + ' мин')
}

function Details({ room, party }: { room: Room; party: HistoryEntry }) {
  const { data: entries, placeholder } = useResource<ResultEntry[]>(historyApi.results(party.id), room.live)
  const stats = useMemo(() => {
    const people = new Map<string, { name: string; emoji: string; total: number }>()
    const clips = new Map<string, { name: string; total: number }>()
    let played = 0
    for (const { item, outcome } of entries ?? []) {
      const { id, name, emoji } = item.author
      people.set(id, { name, emoji, total: (people.get(id)?.total ?? 0) + 1 })
      clips.set(item.videoId, { name: titleOf(item), total: (clips.get(item.videoId)?.total ?? 0) + 1 })
      if (outcome === 'ENDED') played++
    }
    const authors = [...people.values()].sort((a, b) => b.total - a.total)
    const popular = [...clips.entries()].filter(([,v]) => v.total > 1)
      .sort((a,b) => b[1].total - a[1].total).slice(0, 3)
    return { authors, played, popular }
  }, [entries])
  return <section className="subpage">
    <a className="link" href="#history/archive"><Icon name="back"/>Все вечеринки</a>
    <h1>{date.format(party.startedAt)}</h1>
    <p>{time.format(party.startedAt)} — {time.format(party.endedAt)} · {duration(party)}
      {party.reason === 'IDLE' ? ' · Завершена автоматически' : ''}</p>
    {!entries ? placeholder : !entries.length ? <p className="empty">В этот раз без заказов</p> : <>
      <div className="card stats">
        <div className="numbers">
          <div><strong>{entries.length}</strong>Заказов</div>
          <div><strong>{stats.played}</strong>Проиграно</div>
          <div><strong>{stats.authors.length}</strong>Авторов</div>
        </div>
        <h2>Кто заказывал</h2>
        {stats.authors.map((person, i) => <div key={i} className="rank">
          <span>{person.emoji} {person.name}</span><b>{person.total}</b></div>)}
        {!!stats.popular.length && <h2>На повторе</h2>}
        {stats.popular.map(([id, clip]) => <div key={id} className="rank">
          <a target="_blank" rel="noreferrer" href={videoUrl(id)}>{clip.name}</a><b>×{clip.total}</b></div>)}
      </div>
      <h2>Все заказы</h2>
      {!room.snapshot?.party && <p>Начни вечеринку на ТВ, чтобы снова добавить клип.</p>}
      <Tracks room={room} entries={entries} />
    </>}
  </section>
}

function Tracks({ room, entries, current }: { room: Room; entries: ResultEntry[]; current?: QueueItem }) {
  const pending = useRef(new PendingOrder())
  const active = room.snapshot?.party
  function again(item: QueueItem) {
    if (!active || !room.live) return
    void room.run(async () => {
      await room.enqueue(pending.current.forLink(active.id, videoUrl(item.videoId)))
      pending.current.clear()
    })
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

function Recent({ room, party }: { room: Room; party: Party }) {
  const current = party.current?.item
  // Only a switch to another order (including a repeat of the same video)
  // or an empty player can add a result. Position ticks don't fetch history.
  const { data, placeholder } = useResource<ResultEntry[]>(historyApi.recent(party.id), room.live, current?.id)
  return <>
    <h2>Эта вечеринка</h2>
    {!data ? placeholder : !current && !data.length ?
      <p className="empty">Здесь появятся клипы, которые играли на ТВ.</p> : <>
        <p>«Повторить» {current || party.queue.length ? 'добавит клип в конец очереди.' :
          room.snapshot?.tvOnline ? 'сразу запустит клип на ТВ.' : 'добавит клип в очередь.'}</p>
        <Tracks room={room} entries={data} current={current} />
      </>}
  </>
}

export function HistoryPage({ room, id }: { room: Room; id?: string }) {
  const party = room.snapshot?.party
  const owner = room.user!.role === 'OWNER'
  if (owner && (id || !party)) return <Archive room={room} id={id} />
  return <section className="subpage">
    <div className="row history-heading">
      <h1>История</h1>
      {owner && <a className="link" href="#history/archive">Архив<Icon name="right"/></a>}
    </div>
    {party ? <Recent key={party.id} room={room} party={party} /> :
      <p className="empty">Открой «Врубай» на ТВ, чтобы начать вечеринку.</p>}
  </section>
}

function Archive({ room, id }: { room: Room; id?: string }) {
  const { data: parties, placeholder } = useResource<HistoryEntry[]>(historyApi.archive, room.live, room.snapshot?.party?.id)
  const selected = parties?.find(p => p.id === id)
  if (selected) return <Details key={selected.id} room={room} party={selected} />
  return <section className="subpage">
    {room.snapshot?.party && <a className="link" href="#history"><Icon name="back"/>Эта вечеринка</a>}
    <h1>Архив вечеринок</h1>
    {!parties ? placeholder : !parties.length ? <p className="empty">Здесь появится первая завершённая вечеринка</p> :
      parties.map(party => <a key={party.id} className="card archive" href={'#history/' + party.id}>
        <div className="row"><h2>{date.format(party.startedAt)}</h2><Icon name="right"/></div>
        <p>{time.format(party.startedAt)} — {time.format(party.endedAt)} · {duration(party)}</p>
        <div className="rank"><span>{party.avatars.join(' ')}{party.authors > 5 && ' +' + (party.authors - 5)}</span>
          <span>Заказов: <b>{party.count}</b> · Авторов: <b>{party.authors}</b></span></div>
      </a>)}
  </section>
}
