import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parseLink } from '../src/domain/links.ts'
import type { AddRequest, GuestEvent, Position } from '../src/domain/protocol.ts'

test('Kotlin / TypeScript: one order has matching IDs across URL, snapshot and position', () => {
  const example = JSON.parse(readFileSync(new URL('../../protocol/examples.json', import.meta.url), 'utf8'))
  const state: GuestEvent = example.state
  const tick: Position = example.position
  const request: AddRequest = example.submit
  assert.equal(state.type, 'PartySnapshot')
  assert.equal(state.snapshot.version, 1)
  const party = state.snapshot.party
  assert.ok(party?.current)
  assert.equal(party.current.reported, 'PLAYING')
  assert.equal(parseLink(request.url)?.id, party.current.item.videoId)
  assert.equal(tick.type, 'Position')
  assert.equal(tick.partyId, party.id)
  assert.equal(tick.itemId, party.current.item.id)
  assert.equal(tick.attemptId, party.current.attemptId)
  assert.ok(tick.positionMs > party.current.positionMs)
})
