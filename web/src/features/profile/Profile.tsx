import { useState } from 'react'
import type { Profile } from '../../domain/protocol.ts'
import type { ProfileModel } from '../../application/useParty.ts'
import { Confirm, Icon, Vinyl, type Confirmation } from '../../ui/components.tsx'
import { storage } from '../../platform/storage.ts'
import { isAndroidChrome } from '../../platform/installTarget.ts'
import { version } from '../../../package.json'

const avatars = ['🦊','🐼','😎','🪩','🐸','👾','🍒','⚡','🐈','🍉','🐝','🤖','🌵','🦄','🎧','🐧',
  '🦋','🦖','🌙','🌶️','🦝','🐙','🥝','🐥','🚀','🥑','🌈','🦁','🧸','🍄','🌞','🏠']
const adjectives = ['Диско','Техно','Космо','Поп','Неон','Фанк','Инди','Рок']
const names = ['Кот','Киви','Панда','Пилот','Енот','Маг','Кактус','Бит','Лис','Кит']
const pick = (items: string[]) => items[Math.floor(Math.random() * items.length)]

function Editor({ room, current }: { room: ProfileModel; current?: Profile }) {
  const [name, setName] = useState(current?.name ?? '')
  const [emoji, setEmoji] = useState(current?.emoji ?? avatars[0])
  const [expanded, setExpanded] = useState(false)
  const choices = expanded ? avatars : avatars.includes(emoji) && avatars.indexOf(emoji) < 8 ?
    avatars.slice(0, 8) : [emoji, ...avatars.slice(0, 7)]
  const unchanged = current && name.trim() === current.name && emoji === current.emoji
  return <form className="card join" onSubmit={event => {
    event.preventDefault()
    if (name.trim()) room.saveProfile(!!current, name, emoji)
  }}>
    <h2>{current ? 'Имя и аватар' : 'Как тебя зовут?'}</h2>
    <p>Имя и эмодзи увидят в очереди на ТВ.</p>
    <label className="input"><span>{emoji}</span>
      <input aria-label="Имя" autoComplete="nickname" value={name} onChange={e => setName(e.target.value)}
        maxLength={48} required placeholder="Твоё имя" /></label>
    <div className="avatars" role="group" aria-label="Выбери аватар">
      {choices.map(a => <button key={a} type="button" aria-pressed={a === emoji} onClick={() => setEmoji(a)}>{a}</button>)}
    </div>
    <div className="row avatar-tools">
      <button className="link" type="button" onClick={() => {
        setName(pick(adjectives) + ' ' + pick(names))
        setEmoji(pick(avatars.filter(a => a !== emoji)))
      }}><Icon name="random"/>Придумать за меня</button>
      <button className="link" type="button" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
        {expanded ? 'Свернуть' : 'Ещё'}</button>
    </div>
    <button className="primary" disabled={!name.trim() || room.busy || unchanged || (current && !room.live)}>
      {current ? 'Сохранить' : 'Войти'} <Icon name="arrow" /></button>
  </form>
}

export function Join({ room, showWelcome }: { room: ProfileModel; showWelcome: boolean }) {
  return <>
    {showWelcome && <div className="welcome"><Vinyl /><h1>Музыка<br />на <em>ТВ</em></h1></div>}
    <Editor room={room}/>
  </>
}

function InstallInfo({ room }: { room: ProfileModel }) {
  const supported = window.isSecureContext && 'Notification' in window && 'serviceWorker' in navigator
  const [permission, setPermission] = useState(supported ? Notification.permission : 'denied')
  return <section className="card">
    <h2>Врубай <span>v{version}</span></h2>
    <p>{window.isSecureContext && isAndroidChrome(navigator) ?
      'После установки отправляй клипы из YouTube через «Поделиться» → «Врубай».' :
      'Скопируй ссылку из YouTube и вставь её на вкладке «Вечеринка».'}</p>
    {supported && permission === 'default' && <button className="link" onClick={async () => {
      try { setPermission(await Notification.requestPermission()) }
      catch { room.setNotice('Уведомления недоступны в этом браузере') }
    }}>Уведомлять, когда играет мой клип</button>}
    {supported && permission === 'granted' && <p>Уведомления о твоих клипах включены, пока открыто приложение.</p>}
  </section>
}

export function ProfilePage({ room }: { room: ProfileModel }) {
  const [confirm, ask] = useState<Confirmation>()
  const user = room.user!
  return <section className="subpage">
    <h1>Профиль</h1>
    <Editor room={room} current={user.profile} key={JSON.stringify(user.profile)} />
    <InstallInfo room={room}/>
    <button className="link danger" disabled={!room.live || room.busy} onClick={() => ask({
      title: 'Выйти из профиля?',
      body: 'Клипы останутся в очереди. При следующем входе можно выбрать новое имя и аватар.',
      label: 'Выйти', accept: () => room.logout(() => {
        storage('vrubay.draft.' + user.profile.id, '')
        location.replace('/')
      }),
    })}>Выйти</button>
    {confirm && <Confirm action={confirm} close={() => ask(undefined)}/>}
  </section>
}
