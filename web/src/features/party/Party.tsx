import { useRef, useState } from 'react'
import { PendingOrder } from '../../domain/party.ts'
import { parseLink, readShare, youtubeUrl } from '../../domain/links.ts'
import type { PartyPageModel } from '../../application/useParty.ts'
import { Icon, Vinyl } from '../../ui/components.tsx'
import { storage } from '../../platform/storage.ts'
import { ClipPreview } from './ClipPreview.tsx'
import { Queue } from './Queue.tsx'
import { Now } from './Now.tsx'

export const linkError = <p className="error" role="alert">Нужна одна ссылка на видео YouTube или YouTube Music.</p>

type Props = { shared: ReturnType<typeof readShare> | null; consume: () => void }

function AddVideo({ room, shared, consume }: Props & { room: PartyPageModel['order'] }) {
  const { party, live, busy, tvOnline } = room
  const draft = 'vrubay.draft.' + room.user!.profile.id
  const [value, setValue] = useState(() => shared ? shared.link?.url ?? '' : storage(draft))
  const order = useRef(new PendingOrder())
  const link = parseLink(value)
  const [liveOverride, setLiveOverride] = useState<boolean>()
  const isLive = liveOverride ?? link?.isLive ?? false
  const incoming = shared && link
  const canPaste = window.isSecureContext && !!navigator.clipboard?.readText
  const invalid = !link && (!!shared || !!value.trim())

  function edit(value: string) {
    consume()
    setLiveOverride(undefined)
    setValue(value)
    storage(draft, value)
    order.current.clear()
  }
  function cancelShare() {
    consume()
    setLiveOverride(undefined)
    setValue(storage(draft))
    order.current.clear()
  }
  async function paste() {
    try {
      const text = await navigator.clipboard.readText()
      const parsed = readShare(new URLSearchParams({ text })).link
      if (parsed) edit(parsed.url)
      else room.setNotice('В буфере нет одной ссылки на видео YouTube.')
    } catch { room.setNotice('Зажми поле и выбери «Вставить».') }
  }
  function submit() {
    if (!link || !party || !live) return
    room.add(order.current.forLink(party.id, youtubeUrl(link.id, isLive)), () => {
      if (incoming) cancelShare()
      else edit('')
    })
  }

  return <form className={incoming ? 'card incoming' : 'add'} aria-label="Добавить клип"
      onSubmit={event => { event.preventDefault(); submit() }}>
      {incoming ? <div className="row"><h2>Из YouTube</h2>
        <button type="button" aria-label="Отменить добавление" disabled={busy} onClick={cancelShare}>
          <Icon name="close"/></button>
      </div> : <>
        <label htmlFor="url">Ссылка на YouTube или YouTube Music</label>
        <div className="input">
          <input id="url" type="text" inputMode="url" autoComplete="off" autoCapitalize="off"
            spellCheck={false} value={value} placeholder={canPaste ? "Клип, трек или эфир" : "Вставь ссылку вручную"} maxLength={4096}
            readOnly={busy} aria-invalid={invalid} onChange={e => edit(e.target.value)} />
          {value ? <button type="button" aria-label="Очистить ссылку" disabled={busy} onClick={() => edit('')}>
            <Icon name="close" /></button> : canPaste &&
            <button type="button" className="paste" aria-label="Вставить из буфера" disabled={busy} onClick={paste}>
              <Icon name="paste" />Вставить</button>}
        </div>
      </>}
      {link ? <>
        <ClipPreview key={link.id} id={link.id} signedIn large={!!incoming} />
        <label className="live-choice">
          <input type="checkbox" checked={isLive} disabled={busy}
            onChange={event => setLiveOverride(event.target.checked)} />
          Прямой эфир
        </label>
        {isLive && <p>Без перемотки. Если это запись, сними отметку.</p>}
      </> : invalid && linkError}
      {live && !party && incoming && <p>Открой «Врубай» на ТВ, чтобы начать вечеринку.</p>}
      <button className="primary" type="submit" disabled={!live || !party || busy || !link}>
        <Icon name="plus" /> В очередь</button>
      {party && !tvOnline && <p>Как только ТВ вернётся в сеть, очередь продолжится.</p>}
    </form>
}

export function PartyPage({ model, shared, consume }: Props & { model: PartyPageModel }) {
  const { party } = model.order
  return <>
    <AddVideo room={model.order} shared={shared} consume={consume} />
    {party?.current ?
      <Now key={party.current.attemptId} {...model.playback} current={party.current} /> :
      !shared && <section className="card waiting"><Vinyl />
        <h1>{party ? <>Первый<br /><em>клип?</em></> : <>Ждём<br /><em>ТВ</em></>}</h1>
        <p>{party ? 'Вставь ссылку выше' : 'Открой «Врубай» на ТВ'}</p>
      </section>}
    {party && <Queue key={party.id} room={model.queue} party={party} />}
  </>
}
