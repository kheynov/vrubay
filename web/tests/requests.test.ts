import { test } from 'node:test'
import assert from 'node:assert/strict'
import { partyApi } from '../src/data/requests.ts'
import type { Party } from '../src/domain/protocol.ts'

test('queue edits carry the revision, a unique command id and the correct confirmation', async t => {
  const calls = t.mock.method(globalThis, 'fetch', async (_url: string | URL | Request, _init?: RequestInit) => new Response(null, { status: 204 }))
  const party: Party = { id: 'room', revision: 10, queueRevision: 7, queue: [], current: null, startedAt: 0, idleSince: null }
  await partyApi.edit(party, 'NOW', 'clip')
  await partyApi.edit(party, 'MOVE', 'clip', 2)
  const [now, move] = calls.mock.calls.map(({ arguments: [path, init] }) => {
    assert.equal(path, '/api/v2/parties/room/queue-actions')
    assert.equal(init?.method, 'POST')
    const body = JSON.parse(String(init?.body))
    assert.equal(body.queueRevision, 7)
    assert.equal(body.itemId, 'clip')
    assert.ok(body.commandId)
    return body
  })
  assert.notEqual(now.commandId, move.commandId)
  assert.equal(now.confirm, true)
  assert.equal(move.confirm, false)
  assert.equal(move.index, 2)
})

test('removing a request uses DELETE with an idempotency key', async t => {
  const calls = t.mock.method(globalThis, 'fetch', async (_url: string | URL | Request, _init?: RequestInit) => new Response(null, { status: 204 }))
  await partyApi.remove('room', 'clip')
  const [path, init] = calls.mock.calls[0].arguments
  assert.equal(path, '/api/v2/parties/room/items/clip')
  assert.equal(init?.method, 'DELETE')
  assert.ok(new Headers(init?.headers).get('Idempotency-Key'))
})
