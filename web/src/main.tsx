import { useEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { readShare } from './domain/links.ts'
import { useParty } from './application/useParty.ts'
import { isAndroidChrome } from './platform/installTarget.ts'
import { AndroidInstall } from './features/install/AndroidInstall.tsx'
import { ClipPreview } from './features/party/ClipPreview.tsx'
import { Icon } from './ui/components.tsx'
import { Join, ProfilePage } from './features/profile/Profile.tsx'
import { HistoryPage } from './features/history/History.tsx'
import { PartyPage, linkError } from './features/party/Party.tsx'
import './style.css'
import './mobile.css'

const shared = location.pathname === '/share' ? readShare(new URLSearchParams(location.search)) : null
if (shared) history.replaceState(null, '', '/')

function controlAt(target: EventTarget) {
  return (target as Element).closest('button, a[href^="#"]')
}

function App() {
  const pressed = useRef<Element | null>(null)
  const room = useParty()
  const { user, tvOnline, live, notice, unreachable } = room
  const [incoming, setIncoming] = useState(shared)
  const [route, setRoute] = useState(location.hash)
  const owner = user?.role === 'OWNER'
  const historyOpen = route === '#history' || (owner && /^#history\/[-a-zA-Z0-9]+$/.test(route))
  const profile = route === '#profile'
  const tab = historyOpen ? 'history' : profile ? 'profile' : 'party'

  useEffect(() => {
    function change() { setRoute(location.hash); window.scrollTo(0, 0) }
    function tap(event: MouseEvent) {
      if ((event.target as Element).closest('button:enabled,nav a') && navigator.userActivation?.isActive) {
        navigator.vibrate?.(9)
      }
    }
    window.addEventListener('hashchange', change)
    document.addEventListener('click', tap)
    return () => { window.removeEventListener('hashchange', change); document.removeEventListener('click', tap) }
  }, [])

  return <main
    onPointerDownCapture={e => { pressed.current = controlAt(e.target) }}
    onPointerCancelCapture={() => { pressed.current = null }}
    onClickCapture={e => {
      // WebKit can redirect a near miss to a button. Keyboard activation has no pointer down.
      const control = controlAt(e.target)
      if (e.detail && control && control !== pressed.current) {
        e.preventDefault()
        e.stopPropagation()
      }
      pressed.current = null
    }}>
    <header>
      <img src="/icon.svg" width="38" height="38" alt="" /><strong>Врубай</strong>
      {window.isSecureContext && isAndroidChrome(navigator) && <AndroidInstall notice={room.setNotice} />}
      {user && <a className="profile" href="#profile" aria-label={'Профиль: ' + user.profile.name}>
        {user.profile.emoji} <span>{user.profile.name}</span></a>}
    </header>
    {unreachable && <section className="card reconnect" role="status">
      <h2>Подключись к домашнему Wi-Fi</h2><p>Нет связи с сервером. Пробуем снова…</p>
      <button className="link" onClick={room.reconnect}>Повторить сейчас</button>
    </section>}
    {user === undefined ? !unreachable && <div role="status" aria-label="Подключаемся" className="skeleton block" /> :
      !user ? <>
        {incoming?.link ? <section className="card incoming">
          <div className="row"><h2>Из YouTube</h2>
            <button aria-label="Отменить добавление" onClick={() => setIncoming(null)}><Icon name="close"/></button>
          </div>
          <ClipPreview id={incoming.link.id} signedIn={false} />
          <p>Войди, чтобы добавить клип.</p>
        </section> : incoming && linkError}
        <Join room={room.profile} showWelcome={!incoming?.link} />
      </> : <>
        <div className="line"><span className={'signal' + (live && tvOnline ? ' on' : '')}>
          {!live ? 'Подключаемся…' : tvOnline ? 'ТВ в сети' : 'ТВ не в сети'}</span>
          {owner && <span>Владелец</span>}
        </div>
        <div hidden={tab !== 'party'}>
          <PartyPage key={user.profile.id} model={room.partyPage} shared={incoming} consume={() => setIncoming(null)} />
        </div>
        {historyOpen && <HistoryPage key={room.history.party?.startedAt} room={room.history} id={route.split('/')[1]} />}
        {profile && <ProfilePage room={room.profile} key={user.profile.id} />}
        <nav aria-label="Навигация">
          <a href="#party" aria-current={tab === 'party' ? 'page' : undefined}><Icon name="party"/>Вечеринка</a>
          <a href="#history" aria-current={historyOpen ? 'page' : undefined}><Icon name="history"/>История</a>
          <a href="#profile" aria-current={profile ? 'page' : undefined}><Icon name="profile"/>Профиль</a>
        </nav>
      </>}
    {(notice || room.canUndo) && <div role="status" className="toast">
      <span>{notice || 'Клип добавлен'}</span>
      {room.canUndo && <button onClick={room.undoOrder} disabled={!live || room.busy}>Отменить</button>}
    </div>}
  </main>
}

createRoot(document.getElementById('root')!).render(<App />)
if (import.meta.env.PROD && window.isSecureContext && 'serviceWorker' in navigator) void navigator.serviceWorker.register('/sw.js').catch(() => {})
