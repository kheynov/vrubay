import { useLayoutEffect, useRef, useState } from 'react'

interface InstallPrompt extends Event {
  prompt(): Promise<unknown>
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>
}

const device = navigator as Navigator & {
  getInstalledRelatedApps?: () => Promise<{ platform: string }[]>
}
const installedHint = 'После установки выбери в YouTube «Поделиться» → «Врубай».'

export function AndroidInstall({ notice }: { notice: (message: string) => void }) {
  const [installed, setInstalled] = useState(() => matchMedia('(display-mode: standalone)').matches)
  const [prompt, setPrompt] = useState<InstallPrompt>()
  const [pending, setPending] = useState(false)
  const help = useRef<HTMLDialogElement>(null)

  useLayoutEffect(() => {
    if (installed) return
    let disposed = false
    const ready = (event: Event) => {
      event.preventDefault()
      setPrompt(event as InstallPrompt)
    }
    const done = () => {
      setInstalled(true)
      setPrompt(undefined)
      notice(installedHint)
    }
    window.addEventListener('beforeinstallprompt', ready)
    window.addEventListener('appinstalled', done)
    // The same PWA may already be installed when a guest scans the QR in a browser.
    device.getInstalledRelatedApps?.().then(apps => {
      if (!disposed && apps.some(app => app.platform === 'webapp')) setInstalled(true)
    }).catch(() => { /* An unsupported check must not disable manual installation. */ })
    return () => {
      disposed = true
      window.removeEventListener('beforeinstallprompt', ready)
      window.removeEventListener('appinstalled', done)
    }
  }, [installed, notice])

  if (installed) return null

  async function install() {
    if (!prompt) {
      help.current?.showModal()
      return
    }
    help.current?.close()
    setPrompt(undefined) // Each browser event is single-use, even after dismissal.
    setPending(true)
    try {
      await prompt.prompt()
      const choice = await prompt.userChoice
      if (choice.outcome === 'accepted') {
        setInstalled(true)
        notice(installedHint)
      }
    } catch {
      help.current?.showModal()
    } finally {
      setPending(false)
    }
  }

  return <>
    <button className="install" type="button" disabled={pending} onClick={install}>
      <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor"
        strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <path d="M12 3v12m-5-5 5 5 5-5M4 16v4h16v-4" />
      </svg>Установить
    </button>
    <dialog className="install-help" ref={help} aria-labelledby="install-title">
      <img src="/icon.svg" width="50" height="50" alt="" />
      <h2 id="install-title">Установить «Врубай»</h2>
      <p>Отправляй клипы из YouTube через «Поделиться» → «Врубай».</p>
      {!prompt && <>
        <p>В меню <b>⋮</b> выбери <b>«Добавить на главный экран» → «Установить»</b>.</p>
        <p>Если доступен только ярлык, скопируй ссылку из YouTube и вставь её здесь.</p>
      </>}
      <form method="dialog">
        {prompt && <button className="primary" type="button" onClick={install}>Установить приложение</button>}
        <button className={prompt ? 'link' : 'primary'}>{prompt ? 'Не сейчас' : 'Понятно'}</button>
      </form>
    </dialog>
  </>
}
