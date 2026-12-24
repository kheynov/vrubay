import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'

const js = readFileSync(new URL('../../tv/src/main/assets/player.js', import.meta.url), 'utf8')

type Events = {
  onReady: (event: { target: FakePlayer }) => void
  onStateChange: (event: { data: number }) => void
  onError: (event: { data: number }) => void
  onAutoplayBlocked: () => void
}
class FakePlayer {
  position = 0
  plays = 0
  playVideo() { ++this.plays }
  pauseVideo() {}
  destroy() {}
  seekTo(value: number) { this.position = value }
  getCurrentTime() { return this.position }
  getDuration() { return 100 }
}

function setup() {
  const events: Events[] = []
  const players: FakePlayer[] = []
  const callbacks: Record<string, () => void> = {}
  const navigator = { onLine: true }
  let timeout: (() => void) | null = null
  const probe = runInNewContext(js + '\ncreatePlayer()', {
    navigator, location: { origin: 'https://ru.kheynov.vrubay' },
    document: { getElementById: () => ({ appendChild() {} }), createElement: () => ({}) },
    window: {
      addEventListener(name: string, fn: () => void) { callbacks[name] = fn },
      YT: { Player: class extends FakePlayer {
        constructor(_element: unknown, opts: {events: Events}) {
          super()
          events.push(opts.events)
          players.push(this)
        }
      } }
    },
    setTimeout(fn: () => void) { timeout = fn; return 1 },
    clearTimeout() { timeout = null },
  })
  assert.equal(probe.snapshot().state, 'idle')
  probe.load('a', 'video', 0, true)
  return {
    ...probe, navigator, callbacks, events, players,
    tick: () => timeout?.(),
    ready: (i = 0) => events[i].onReady({target: players[i]}),
    state: (i: number, data: number) => events[i].onStateChange({data}),
  }
}

test('restart seeks the same clip to zero without changing play or pause', () => {
  for (const [code, state] of [[1, 'playing'], [2, 'paused']] as const) {
    const p = setup()
    p.ready()
    p.state(0, 1)
    p.command('a', 'SEEK', 31000)
    p.state(0, code)
    p.tick()
    assert.equal(p.snapshot().positionMs, 31000)
    p.command('a', 'SEEK', 0)
    const result = p.snapshot()
    assert.equal(result.key, 'a')
    assert.equal(result.positionMs, 0)
    assert.equal(result.state, state)
    assert.equal(p.players.length, 1)
  }
})

test('the server, not ENDED, selects the next video; callbacks stay scoped to an attempt', () => {
  const p = setup()
  p.ready()
  p.state(0, 1)
  p.command('a', 'SEEK', 99000)
  p.state(0, 2)
  p.tick()
  const paused = p.snapshot()
  assert.equal(paused.positionMs, 99000)
  assert.equal(paused.events.at(-1).type, 'Paused')
  p.state(0, 0)
  p.state(0, 0)
  const ended = p.snapshot()
  assert.equal(ended.events.length, 1)
  assert.equal(ended.events[0].type, 'Ended')
  assert.equal(p.players.length, 1)
  assert.equal(p.snapshot().events.length, 0)
  p.load('b', 'video', 2000, true)
  p.ready(1)
  p.state(0, 0)
  p.events[0].onError({data: 150})
  p.command('a', 'SEEK', 100)
  assert.equal(p.snapshot().positionMs, 2000)
  assert.equal(p.snapshot().events.length, 0)
  p.stop()
  p.state(1, 0)
  assert.equal(p.snapshot().key, '')
  assert.equal(p.snapshot().events.length, 0)
})
test('unavailable video reports failure once; global errors hold playback', () => {
  for (const code of [2, 100, 101, 150]) {
    const p = setup()
    p.events[0].onError({data: code})
    assert.equal(p.snapshot().events[0].type, 'Failed')
    assert.equal(p.players.length, 1)
    p.load('b', 'other', 0, true)
    p.events[1].onError({data: 153})
    assert.equal(p.snapshot().events[0].type, 'PlayerError')
    assert.equal(p.snapshot().state, 'held')
  }
})
test('autoplay denied and never-ready timeout do not advance', () => {
  const p = setup()
  p.ready()
  p.events[0].onAutoplayBlocked()
  p.tick()
  assert.equal(p.snapshot().events[0].type, 'AutoplayBlocked')
  const q = setup()
  q.tick()
  assert.equal(q.snapshot().events[0].type, 'PlayerError')
})
test('restoring a paused attempt does not play until requested; seeks survive loading', () => {
  const p = setup()
  p.load('b', 'other', 23000, false)
  assert.equal(p.snapshot().state, 'paused')
  assert.equal(p.players.length, 1)
  p.command('b', 'SEEK', 26000)
  p.command('b', 'PLAY')
  p.ready(1)
  assert.equal(p.players[1].plays, 1)
  assert.equal(p.snapshot().positionMs, 26000)
  p.navigator.onLine = false
  p.callbacks.offline()
  p.events[1].onError({data: 150})
  assert.equal(p.snapshot().state, 'held')
  p.navigator.onLine = true
  p.command('b', 'PLAY')
  p.ready(2)
  assert.equal(p.snapshot().positionMs, 26000)
})
test('a pause before player readiness cancels the pending autoplay', () => {
  const p = setup()
  p.command('a', 'PAUSE')
  p.ready()
  assert.equal(p.players[0].plays, 0)
  assert.equal(p.snapshot().events[0].type, 'Paused')
})

test('temporary errors reload at the saved position and stop retrying after three attempts', () => {
  const p = setup()
  p.ready()
  p.state(0, 1)
  p.command('a', 'SEEK', 33000)
  for (let i = 0; i < 4; i++) {
    p.events[i].onError({data: 5})
    p.tick()
    if (i < 3) p.ready(i + 1)
  }
  assert.equal(p.players.length, 4)
  assert.equal(p.snapshot().positionMs, 33000)
  assert.equal(p.snapshot().state, 'held')
  p.command('a', 'PLAY')
  p.ready(4)
  assert.equal(p.players[4].position, 33)
})

test('offline resumes only an active video and never replays a stopped attempt', () => {
  const p = setup()
  p.ready()
  p.state(0, 1)
  p.navigator.onLine = false
  p.callbacks.offline()
  p.navigator.onLine = true
  p.callbacks.online()
  p.ready(1)
  assert.equal(p.players[1].plays, 1)
  p.state(1, 2)
  p.callbacks.offline()
  p.callbacks.online()
  p.tick()
  assert.equal(p.players.length, 2)
  p.command('a', 'PLAY')
  p.events[2].onError({data: 5})
  p.stop()
  p.tick()
  assert.equal(p.players.length, 3)
})
