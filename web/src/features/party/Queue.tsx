import { useLayoutEffect, useRef, useState, type PointerEvent } from 'react'
import { partyApi } from '../../data/requests.ts'
import type { Party, QueueEdit } from '../../domain/protocol.ts'
import type { Room } from '../../application/useParty.ts'
import { Caption, Confirm, Cover, Icon, Sheet, type Confirmation } from '../../ui/components.tsx'
import { titleOf } from '../../domain/video.ts'

type Drag = { from: number; to: number; revision: number; y: number; top: number; id: string }

export function Queue({ room, party }: { room: Room; party: Party }) {
  const [menu, setMenu] = useState('')
  const [confirm, ask] = useState<Confirmation>()
  const [drag, setDrag] = useState<Drag>()
  const list = useRef<HTMLOListElement>(null)
  const positions = useRef(new Map<string, number>())
  const owner = room.user!.role === 'OWNER'
  const queue = party.queue
  const index = queue.findIndex(item => item.id === menu)
  const selected = queue[index]
  const disabled = !room.live || room.busy

  useLayoutEffect(() => {
    const next = new Map<string, number>()
    for (const li of list.current!.querySelectorAll('li')) {
      const id = li.dataset.id!
      const before = positions.current.get(id)
      next.set(id, li.offsetTop)
      if (before !== undefined && before !== li.offsetTop && !matchMedia('(prefers-reduced-motion: reduce)').matches) {
        li.animate([{ transform: 'translateY(' + (before - li.offsetTop) + 'px)' }, { transform: 'none' }],
          { duration: 260, easing: 'ease-out' })
      }
    }
    positions.current = next
  }, [queue])
  useLayoutEffect(() => { setDrag(undefined) }, [party.revision, disabled])
  useLayoutEffect(() => {
    if (menu && !selected) { setMenu(''); ask(undefined) }
  }, [menu, selected])

  function edit(action: QueueEdit, itemId?: string, index?: number) {
    setMenu('')
    void room.run(async () => {
      await partyApi.edit(party, action, itemId, index)
    })
  }
  function move(e: PointerEvent<HTMLButtonElement>) {
    if (!drag || !e.currentTarget.hasPointerCapture(e.pointerId)) return
    const y = e.clientY
    if (y < 70) window.scrollBy(0, -14)
    if (y > window.innerHeight - 108) window.scrollBy(0, 14)
    const rows = [...list.current!.querySelectorAll('li')]
    let to = drag.from
    for (const [i, row] of rows.entries()) {
      if (i === drag.from) continue
      const box = row.getBoundingClientRect()
      if (i < drag.from && y < box.top + box.height / 2) to = Math.min(to, i)
      if (i > drag.from && y > box.top + box.height / 2) to = Math.max(to, i)
    }
    setDrag({ ...drag, y: y + window.scrollY, to })
  }
  function drop() {
    if (drag && drag.from !== drag.to && drag.revision === party.revision && !disabled) edit('MOVE', drag.id, drag.to)
    setDrag(undefined)
  }
  function remove() {
    setMenu('')
    void room.run(async () => {
      await partyApi.remove(party.id, selected.id)
      room.setNotice('Заказ удалён')
    })
  }

  return <section className="queue">
    <div className="row"><h2>Очередь <span>{queue.length}</span></h2>
      {owner && queue.length > 0 && <button className="link" disabled={disabled} onClick={() => ask({
        title: 'Очистить очередь?', body: 'Все ожидающие клипы будут удалены. Текущее видео продолжит играть.',
        label: 'Очистить', accept: () => edit('CLEAR'),
      })}>Очистить</button>}</div>
    {!queue.length && <p className="empty">{party.current ? 'Что включим дальше?' : 'Здесь появятся ваши клипы'}</p>}
    <ol ref={list}>{queue.map((item, i) => {
      const mine = item.author.id === room.user!.profile.id
      const active = drag?.id === item.id
      const target = drag && drag.to !== drag.from && drag.to === i
      return <li key={item.id} data-id={item.id}
        className={[mine && 'mine', active && 'moving', target && (drag.to < drag.from ? 'before' : 'after')].filter(Boolean).join(' ')}
        style={active ? { transform: 'translateY(' + (drag.y - drag.top) + 'px)' } : undefined}>
        <div className="row">
          {owner && queue.length > 1 ?
            <button disabled={disabled} className="grip" aria-label={'Переместить клип ' + (i + 1)}
              onPointerDown={e => {
                if (!e.isPrimary || e.button !== 0) return
                e.currentTarget.setPointerCapture(e.pointerId)
                const top = e.clientY + window.scrollY
                setDrag({ from: i, to: i, top, y: top, revision: party.revision, id: item.id })
              }} onPointerMove={move} onPointerUp={drop} onPointerCancel={() => setDrag(undefined)}
              onLostPointerCapture={() => setDrag(undefined)}
              onClick={e => { if (!e.detail) setMenu(item.id) }}><Icon name="drag"/></button> : <small>{i + 1}</small>}
          <Cover id={item.videoId} /><Caption item={item} mine={mine} />
          {(owner || mine) && <button className="more" aria-label="Действия с клипом" aria-expanded={menu === item.id}
            onClick={() => setMenu(item.id)}><Icon name="more" /></button>}
          <button type="button" className="play-now" aria-label={'Играть сейчас: ' + titleOf(item)}
            disabled={disabled || !room.snapshot?.tvOnline || !party.current || !!drag}
            onClick={() => edit('NOW', item.id)}>
            <Icon name="play" /><span>Играть сейчас</span>
          </button>
        </div>
      </li>
    })}</ol>
    {selected && !confirm && <Sheet title="Действия с клипом" close={() => setMenu('')}>
      <div className="row selected"><Cover id={selected.videoId}/><Caption item={selected}/></div>
      <fieldset className="options" disabled={disabled}>
        {owner && <>
          {index > 0 && <button onClick={() => edit('NEXT', selected.id)}>Следующим</button>}
          {index > 0 && <button onClick={() => edit('MOVE', selected.id, index - 1)}>Выше</button>}
          {index + 1 < queue.length && <button onClick={() => edit('MOVE', selected.id, index + 1)}>Ниже</button>}
        </>}
        <button className="danger" onClick={() => ask({
          title: 'Убрать из очереди?', body: titleOf(selected), label: 'Убрать', accept: remove,
        })}>Убрать</button>
      </fieldset>
    </Sheet>}
    {owner && <button className="link danger" disabled={disabled} onClick={() => ask({
      title: 'Завершить вечеринку?', body: 'Воспроизведение остановится. Заказы останутся в истории.',
      label: 'Завершить', accept: () => { void room.run(async () => {
        await partyApi.finish(party.id)
      }) },
    })}>Завершить вечеринку</button>}
    {confirm && <Confirm action={confirm} close={() => { ask(undefined); setMenu('') }} />}
  </section>
}
