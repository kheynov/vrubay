import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import type { Position, SeekRequested, Snapshot } from '../src/domain/protocol.ts'
import { applyEvent, clearSeek, PendingOrder, seekReached } from '../src/domain/party.ts'

const example = JSON.parse(readFileSync(new URL('../../protocol/examples.json', import.meta.url), 'utf8'))
const initial: Snapshot = example.state.snapshot
const seek: SeekRequested = example.seek
const tick: Position = example.position

test('latest accepted seek replaces both phones’ targets before the TV reports progress', () => {
  const local = { commandId: seek.commandId, fromMs: 17400, targetMs: seek.positionMs }
  const first = applyEvent({ ...initial, pendingSeek: local }, seek)!
  assert.equal(first.pendingSeek?.targetMs, 90000)
  const second = { ...seek, revision: seek.revision + 1, commandId: 'b', positionMs: 120000 }
  const latest = applyEvent(first, second)!
  assert.equal(latest.pendingSeek?.targetMs, 120000)
  assert.equal(latest.party!.current!.positionMs, 17400)
  assert.equal(clearSeek(latest, local), latest)
  assert.equal(clearSeek(latest, first.pendingSeek!), latest)
  assert.equal(applyEvent(latest, seek), latest)
  assert.equal(applyEvent(latest, second), latest)

  const snapshot = { ...initial, party: { ...initial.party!, revision: second.revision } }
  const repeated = applyEvent(latest, { type: 'PartySnapshot', snapshot })!
  assert.equal(repeated.pendingSeek, latest.pendingSeek)
  const oldTick = applyEvent(repeated, { ...tick, positionMs: 90200 })!
  assert.equal(oldTick.pendingSeek, latest.pendingSeek)
  const confirmed = applyEvent(oldTick, { ...tick, positionMs: 120350 })!
  assert.equal(confirmed.pendingSeek, undefined)
  assert.equal(confirmed.party!.current!.positionMs, 120350)
  assert.equal(applyEvent(confirmed, seek), confirmed)
})

test('seek intent is scoped to the current session, clip and playback attempt', () => {
  for (const field of ['partyId', 'itemId', 'attemptId']) {
    assert.equal(applyEvent(initial, { ...seek, [field]: 'old' }), initial)
  }
  const pending = applyEvent(initial, seek)!
  assert.equal(applyEvent(pending, example.state), pending)
  const party = { ...pending.party!, current: { ...pending.party!.current!, attemptId: 'new' } }
  for (const snapshot of [{ ...initial, party }, { ...pending, pendingSeek: undefined, tvOnline: false }]) {
    assert.equal(applyEvent(pending, { type: 'PartySnapshot', snapshot })!.pendingSeek, undefined)
  }
  assert.equal(applyEvent(pending, { type: 'PartyFinished', partyId: seek.partyId, reason: 'IDLE' })!.pendingSeek, undefined)
})

test('seek timeout restores the most recent TV position, not the pre-seek position', () => {
  const pending = applyEvent(initial, seek)!
  const later = applyEvent(pending, tick)!
  const restored = clearSeek(later, pending.pendingSeek!)!
  assert.equal(restored.pendingSeek, undefined)
  assert.equal(restored.party!.current!.positionMs, tick.positionMs)
})

test('progress and finish apply only to the same party, item and playback attempt', () => {
  const { state, position } = example
  const prev = applyEvent(null, state)!
  for (const field of ['partyId', 'itemId', 'attemptId']) {
    assert.equal(applyEvent(prev, { ...position, [field]: 'old' }), prev)
  }
  assert.equal(applyEvent(prev, position)?.party?.current?.positionMs, position.positionMs)
  assert.equal(applyEvent(prev, { type: 'PartyFinished', partyId: 'old', reason: 'IDLE' }), prev)
  assert.equal(applyEvent(prev, { type: 'PartyFinished', partyId: position.partyId, reason: 'IDLE' })?.party, null)
})

test('seek holds the target through old snapshots and accepts the first matching TV tick', () => {
  const seek = { fromMs: 13000, targetMs: 124848 }
  assert.equal(seekReached(seek, 13000), false)
  assert.equal(seekReached(seek, 14200), false)
  assert.equal(seekReached(seek, 124848), true)
  assert.equal(seekReached(seek, 126100), true)
  assert.equal(seekReached({ fromMs: 13000, targetMs: 12000 }, 13000), false)
})

test('backward and repeated seeks ignore previous targets and allow slight player rounding', () => {
  const latest = { fromMs: 90000, targetMs: 30000 }
  assert.equal(seekReached(latest, 91000), false)
  assert.equal(seekReached(latest, 60000), false)
  assert.equal(seekReached(latest, 29980), true)
  assert.equal(seekReached({ fromMs: 40000, targetMs: 0 }, 0), true)
})

test('retry after an uncertain response reuses the command id only for one order', () => {
  const pending = new PendingOrder()
  const first = pending.forLink('party', 'url')
  assert.deepEqual(pending.forLink('party', 'url'), first)
  pending.clear()
  const second = pending.forLink('party', 'url')
  assert.notEqual(first.commandId, second.commandId)
  assert.notEqual(second.commandId, pending.forLink('new', 'url').commandId)
})
