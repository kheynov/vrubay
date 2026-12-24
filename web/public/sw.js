// Never cache a party, pairing token or shared URL. Only a network error gets the offline screen.
self.addEventListener('fetch', event => {
  if (event.request.mode !== 'navigate') return
  event.respondWith(fetch(event.request).catch(() => new Response(
    `<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
    <title>Врубай · Нет связи</title>
    <style>body{background:#10111e;color:white;font:16px/1.5 system-ui;display:grid;min-height:94vh;place-items:center}
    main{max-width:320px;padding:24px}b{color:#c6ff6a}h1{line-height:1.12;letter-spacing:-1px}
    p{color:#bfc0d2}button{background:#c6ff6a;border:0;border-radius:16px;clip-path:border-box;padding:16px;width:100%;font:bold 16px system-ui}
    button:focus-visible{outline:2px solid currentColor;outline-offset:-4px}</style>
    <main><b>ВРУБАЙ</b><h1>Подключись к домашнему Wi-Fi</h1>
    <p>Сервер недоступен. Проверь подключение и попробуй снова.</p>
    <button>Повторить</button></main>
    <script>
      const retry = document.querySelector('button')
      let pressed = false
      document.onpointerdown = e => { pressed = e.target === retry }
      document.onpointercancel = () => { pressed = false }
      retry.onclick = e => { if (!e.detail || pressed) location.reload() }
      window.addEventListener('online', () => location.reload())
    </script></html>`,
    { status: 503, headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' } }
  )))
})

self.addEventListener('notificationclick', event => {
  event.notification.close()
  event.waitUntil(self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then(list => {
    const app = list.find(client => new URL(client.url).pathname === '/')
    return app ? app.focus() : self.clients.openWindow('/')
  }))
})
