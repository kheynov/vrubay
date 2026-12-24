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
  duration = 100
  data?: { isLive?: boolean; video_id?: string; isLiveContent?: boolean }
  getVideoData() { return this.data }
  getDuration() { return this.duration }
}

function setup(now = Date.now) {
  const events: Events[] = []
  const players: FakePlayer[] = []
  const callbacks: Record<string, () => void> = {}
  const navigator = { onLine: true }
  let timeout: (() => void) | null = null
  const probe = runInNewContext(js + '\ncreatePlayer()', {
    Date: { now }, navigator, location: { origin: 'https://ru.kheynov.vrubay' },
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
    p.command('a', 'SEEK', 31000, 'seek-1')
    assert.equal(p.snapshot().seekId, 'seek-1')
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
  q.hold()
  assert.equal(q.snapshot().state, 'held')
  assert.equal(q.snapshot().events.length, 0)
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

test('offline holds the current clip, and only the coordinator can request a retry', () => {
  const p = setup()
  p.ready()
  p.state(0, 1)
  p.command('a', 'SEEK', 33000)
  p.navigator.onLine = false
  p.callbacks.offline()
  assert.equal(p.snapshot().online, false)
  p.navigator.onLine = true
  assert.equal(p.snapshot().state, 'held')
  assert.equal(p.players.length, 1)
  p.command('a', 'PLAY')
  p.ready(1)
  assert.equal(p.players[1].position, 33)
  p.stop()
  p.command('a', 'PLAY')
  assert.equal(p.players.length, 2)
})

test('live ignores elapsed time, seeks and stale resume positions even after network loss', () => {
  const p = setup()
  p.load('live', 'stream', 24000, true, true)
  p.ready(1)
  const player = p.players[1]
  assert.equal(player.position, 0)
  player.position = 120000
  p.state(1, 1)
  p.command('live', 'SEEK', 2000)
  assert.equal(player.position, 120000)
  const snapshot = p.snapshot()
  assert.equal(snapshot.durationMs, 0)
  assert.equal(snapshot.positionMs, 0)
  assert.equal(snapshot.events[0].positionMs, 0)
  p.callbacks.offline()
  p.command('live', 'PLAY')
  p.ready(2)
  assert.equal(p.players[2].position, 0)
  p.state(2, 1)
  p.state(2, 0)
  assert.equal(p.snapshot().events.at(-1).type, 'Ended')
  p.load('vod', 'clip', 34000, true)
  p.ready(3)
  assert.equal(p.players[3].position, 34)
  assert.equal(p.snapshot().durationMs, 100000)
})

test('a watch link can be live and an archived /live link becomes seekable without reloading', () => {
  const p = setup()
  p.players[0].data = { video_id: 'video', isLive: true }
  p.ready()
  p.state(0, 1)
  const live = p.snapshot()
  assert.equal(live.events[0].type, 'Live')
  assert.equal(live.durationMs, 0)
  p.command('a', 'SEEK', 2000)
  assert.equal(p.players[0].position, 0)
  assert.equal(p.snapshot().events.length, 0)

  p.load('b', 'replay', 0, true, true)
  p.ready(1)
  p.players[1].data = { video_id: 'video', isLive: false }
  assert.equal(p.snapshot().events.length, 0)
  p.players[1].data = { video_id: 'replay', isLive: false, isLiveContent: true }
  assert.equal(p.snapshot().events[0].type, 'OnDemand')
  p.command('b', 'SEEK', 2000)
  assert.equal(p.snapshot().positionMs, 2000)
  assert.equal(p.snapshot().durationMs, 100000)
  assert.equal(p.players.length, 2)
})

test('without an explicit flag, compare duration only after playback advances', () => {
  const p = setup()
  const player = p.players[0]
  player.duration = 0
  p.ready()
  p.state(0, 1)
  assert.equal(p.snapshot().events.length, 1)
  player.duration = 123
  player.position = 12
  assert.equal(p.snapshot().events.length, 0)
  player.duration += 10
  player.position += 10
  assert.equal(p.snapshot().events[0].type, 'Live')

  p.load('archive', 'recording', 0, true, true)
  p.ready(1)
  p.state(1, 1)
  p.snapshot()
  p.players[1].position = 11
  assert.equal(p.snapshot().events[0].type, 'OnDemand')
  assert.equal(p.snapshot().positionMs, 11000)
})

test('CC follows the actual track, restores the chosen language and ignores stale commands', () => {
  const p = setup()
  const lang = { languageCode: 'fr' }
  let track: object = lang
  const changes: object[] = []
  Object.assign(p.players[0], {
    getOption: (_: string, key: string) => key === 'track' ? track : [{languageCode: 'ru'}, lang],
    setOption(module: string, key: string, value: object) {
      assert.equal(module, 'captions')
      assert.equal(key, 'track')
      changes.push(value)
    },
  })
  p.ready()
  assert.equal(p.snapshot().events[0].type, 'CaptionsOn')
  p.command('stale', 'CAPTIONS_OFF')
  assert.equal(changes.length, 0)
  p.command('a', 'CAPTIONS_OFF')
  assert.equal(JSON.stringify(changes[0]), '{}')
  assert.equal(p.snapshot().events.length, 0)
  track = {}
  assert.equal(p.snapshot().events[0].type, 'CaptionsOff')
  p.command('a', 'CAPTIONS_ON')
  assert.equal(changes[1], lang)
  track = lang
  assert.equal(p.snapshot().events[0].type, 'CaptionsOn')
  assert.equal(p.snapshot().events.length, 0)
  assert.equal(p.players[0].plays, 1)
  p.load('b', 'different', 0, true)
  p.ready(1)
  assert.equal(p.snapshot().events.length, 0)
})

test('CC waits for the module, confirms the first track and handles a missing track without restarting', () => {
  let now = 0
  const p = setup(() => now)
  let tracks: object[] = []
  let current = {}
  let loads = 0
  Object.assign(p.players[0], {
    getOption: (_: string, key: string) => key === 'track' ? current : tracks,
    loadModule: () => { loads++ },
    setOption: (_: string, _key: string, value: object) => { current = value },
  })
  p.ready()
  assert.equal(p.snapshot().events[0].type, 'CaptionsOff')
  p.command('a', 'CAPTIONS_ON')
  assert.equal(loads, 1)
  assert.equal(p.snapshot().events.length, 0)
  tracks = [{languageCode: 'es'}]
  p.snapshot()
  assert.equal(p.snapshot().events[0].type, 'CaptionsOn')
  p.load('b', 'empty', 0, true)
  Object.assign(p.players[1], {
    getOption: () => undefined, loadModule() {}, setOption() {},
  })
  p.ready(1)
  p.snapshot()
  p.command('b', 'CAPTIONS_ON')
  now += 4500
  assert.equal(p.snapshot().events[0].type, 'CaptionsUnavailable')
  assert.equal(p.snapshot().events.length, 0)
  assert.equal(p.players[1].plays, 1)
})

test('an unsupported captions API cannot stop playback', () => {
  const p = setup()
  Object.assign(p.players[0], { getOption() { throw new Error('unsupported') }, setOption() {} })
  p.ready()
  assert.equal(p.snapshot().events[0].type, 'CaptionsUnavailable')
  assert.equal(p.players[0].plays, 1)
  assert.equal(p.snapshot().events.length, 0)
})

test('CC ignores a cached language after unload and waits for the module before restoring it', () => {
  let now = 0
  const p = setup(() => now)
  let loaded = true
  let lang: object = { languageCode: 'ru' }
  const commands: string[] = []
  Object.assign(p.players[0], {
    getOptions: () => loaded ? ['captions'] : [],
    getOption: (_: string, key: string) => key === 'track' ? lang : [lang],
    unloadModule: () => { loaded = false; commands.push('unload') },
    loadModule: () => { commands.push('load') },
    setOption: (_: string, _key: string, value: {languageCode?: string}) => {
      if (value.languageCode) { lang = value; commands.push(value.languageCode) }
    },
  })
  p.ready()
  assert.equal(p.snapshot().events[0].type, 'CaptionsOn')
  p.command('a', 'CAPTIONS_OFF')
  now += 1200
  p.snapshot()
  assert.equal(p.snapshot().events[0].type, 'CaptionsOff')
  now += 4500
  assert.equal(p.snapshot().events.length, 0)
  p.command('a', 'CAPTIONS_ON')
  assert.deepEqual(commands, ['unload', 'load'])
  lang = {}
  loaded = true
  p.snapshot()
  assert.equal(p.snapshot().events[0].type, 'CaptionsOn')
  assert.deepEqual(commands, ['unload', 'load', 'ru'])
  assert.equal(p.players[0].plays, 1)
})

test('a stale iframe track after CC changes does not lock the controls', () => {
  for (const initial of [true, false]) {
    let now = 0
    const p = setup(() => now)
    const language = { languageCode: 'ru' }
    const writes: object[] = []
    Object.assign(p.players[0], {
      getOptions: () => ['captions'],
      getOption: (_: string, key: string) => key === 'track' ? (initial ? language : {}) : [language],
      loadModule() {}, unloadModule() {},
      setOption: (_: string, _key: string, value: object) => writes.push(value),
    })
    p.ready()
    p.snapshot()
    for (const enabled of [!initial, initial]) {
      p.command('a', enabled ? 'CAPTIONS_ON' : 'CAPTIONS_OFF')
      now += 2400
      assert.equal(p.snapshot().events[0].type, enabled ? 'CaptionsOn' : 'CaptionsOff')
      now += 4000
      assert.equal(p.snapshot().events.length, 0)
    }
    assert.equal(writes.length, 2)
  }
})
