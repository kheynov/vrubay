// Starts the packaged application on loopback with an isolated SQLite file. Node 24+.
import assert from 'node:assert/strict'
import { spawn, execFileSync } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { once } from 'node:events'
import { mkdtempSync, rmSync } from 'node:fs'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'

const root = fileURLToPath(new URL('../', import.meta.url))
const jar = join(root, 'backend/build/libs/vrubay.jar')
const pick = createServer().listen(0, '127.0.0.1')
await once(pick, 'listening')
const port = pick.address().port
await new Promise(resolve => pick.close(resolve))
const origin = 'http://127.0.0.1:' + port
const dir = mkdtempSync(join(tmpdir(), 'vrubay-smoke-'))
const env = {
  ...process.env, VRUBAY_TITLES: 'off',
  VRUBAY_DB: join(dir, 'data/vrubay.sqlite'),
  VRUBAY_TV_TOKEN: randomBytes(32).toString('hex'),
  VRUBAY_PORT: String(port), VRUBAY_BIND: '127.0.0.1', VRUBAY_ORIGIN: origin,
}
delete env.VRUBAY_WEB_ROOT // Test bundled resources, never a developer's dist/ directory.
let server
async function start() {
  server = spawn('java', ['-jar', jar], { env, cwd: dir, stdio: ['ignore', 'ignore', 'inherit'] })
  for (let i = 0; i < 100; ++i) {
    if (server.exitCode !== null) break
    const ready = await fetch(origin + '/health').catch(() => undefined)
    if (ready?.ok) return
    await sleep(100)
  }
  throw Error('Server did not start')
}
async function stop() {
  if (server && server.exitCode === null && server.signalCode === null) {
    const stopped = once(server, 'exit')
    server.kill('SIGTERM')
    await stopped
  }
}
async function call(path, body, auth = {}) {
  const res = await fetch(origin + '/api/v1' + path, {
    method: body === undefined ? 'GET' : 'POST',
    headers: { ...(!auth.authorization && { origin }), 'content-type': 'application/json', ...auth },
    body: JSON.stringify(body),
  })
  assert.equal(res.status, 200, path + ': ' + res.status)
  return res
}
function session(res) {
  return { cookie: res.headers.get('set-cookie').split(';')[0] }
}

try {
  await start()
  const main = await (await fetch(origin + '/')).text()
  assert.match(main, /Врубай/)
  const share = await fetch(origin + '/share?text=demo', { redirect: 'error' })
  assert.equal(await share.text(), main)
  const manifest = await (await fetch(origin + '/manifest.webmanifest')).json()
  assert.equal(manifest.share_target.action, '/share')
  assert.equal(manifest.share_target.method, 'GET')
  for (const {src} of manifest.icons) {
    const icon = await fetch(origin + src)
    assert.equal(icon.status, 200)
    assert.match(icon.headers.get('content-type'), /^image\/png/)
  }
  const worker = await fetch(origin + '/sw.js')
  assert.equal(worker.status, 200)
  assert.match(worker.headers.get('content-type'), /javascript/)
  const assets = [...main.matchAll(/(?:src|href)="(\/assets\/[^"]+)"/g)]
  assert.ok(assets.length >= 2)
  for (const [, path] of assets) assert.equal((await fetch(origin + path)).status, 200, path)
  assert.equal((await fetch(origin + '/migrations/001.sql')).status, 404)
  const guest = session(await call('/sessions/guest', { name: 'Саша', emoji: '🐱' }))
  // No metadata resolver for arbitrary music links, including requests from old tabs.
  const removed = await fetch(origin + '/api/v1/yandex/resolve', {
    method: 'POST', headers: { origin, 'content-type': 'application/json', ...guest },
    body: '{}',
  })
  assert.ok([404, 405].includes(removed.status))
  const tv = { authorization: 'Bearer tv.' + randomBytes(32).toString('hex') }
  assert.deepEqual(await (await call('/tv/pair', {}, tv)).json(), {})
  const { party } = await (await call('/tv/parties/open', {}, tv)).json()
  const preview = await call('/videos/kXYiU_JCYtU/preview', undefined, guest)
  assert.deepEqual(await preview.json(), { title: null, channel: null })
  assert.equal((await (await call('/parties/current', undefined, guest)).json()).party.queue.length, 0)
  const path = '/parties/' + party.id + '/requests'
  const input = { commandId: 'smoke', url: 'https://youtu.be/kXYiU_JCYtU' }
  const ack = await (await call(path, input, guest)).json()
  const link = execFileSync('java', ['-jar', jar, 'pair-owner'], { env, cwd: dir, encoding: 'utf8' }).trim()
  const url = new URL(link)
  const page = await fetch(url)
  assert.equal(page.status, 200)
  const owner = session(await call('/pairings/owner/confirm', { token: url.hash.slice(1) }))
  await stop()
  await start()
  const current = await (await call('/parties/current', undefined, guest)).json()
  assert.equal(current.party.id, party.id)
  assert.equal(current.party.queue.length, 1)
  assert.equal(current.party.queue[0].id, ack.itemId)
  assert.deepEqual(await (await call(path, input, guest)).json(), ack)
  await call('/parties/' + party.id + '/finish', { confirm: true, commandId: 'end' }, owner)
  const history = await (await call('/history', undefined, owner)).json()
  assert.equal(history[0].id, party.id)
  console.log('OK: PWA, SW, /share, preview, automatic TV registration, TV open, guest order, owner pairing, process restart, replay, history')
} finally {
  await stop()
  rmSync(dir, { recursive: true, force: true })
}
