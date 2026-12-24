import { newCommandId } from '../platform/commandId.ts'
import type { GuestEvent, Snapshot } from './protocol.ts'

export type PendingSeek = { commandId: string; targetMs: number }
export type LiveSnapshot = Snapshot & { pendingSeek?: PendingSeek }

// A failed POST only owns the exact request that started it.
export function clearSeek(state: LiveSnapshot | null, request: PendingSeek): LiveSnapshot | null {
  return state?.pendingSeek === request ? { ...state, pendingSeek: undefined } : state
}

function withProgress(previous: LiveSnapshot | null, next: LiveSnapshot): LiveSnapshot {
  const pending = previous?.pendingSeek
  const current = next.party?.current
  if (!pending || !current || !next.tvOnline || current.reported === 'BLOCKED' ||
      previous.party?.id !== next.party?.id || previous.party?.current?.attemptId !== current.attemptId ||
      previous.party.current.item.id !== current.item.id) {
    return next
  }
  return { ...next, pendingSeek: pending }
}

export function applyEvent(previous: LiveSnapshot | null, event: GuestEvent): LiveSnapshot | null {
  const party = previous?.party
  if (event.type === 'PartySnapshot') {
    const next = event.snapshot.party
    if (party && next?.id === party.id && next.revision < party.revision) return previous
    return withProgress(previous, event.snapshot)
  }
  if (!previous || !party) return previous
  if (event.type === 'PartyFinished' && event.partyId === party.id) {
    return { ...previous, party: null, pendingSeek: undefined }
  }
  const current = party.current
  if ((event.type !== 'Position' && event.type !== 'SeekRequested' && event.type !== 'SeekResult') || event.partyId !== party.id ||
      !current || current.item.id !== event.itemId || current.attemptId !== event.attemptId) return previous

  if (event.type === 'SeekRequested') {
    if (event.revision <= party.revision || !previous.tvOnline) return previous
    // Keep confirmed progress separate, even when two people seek before the next TV tick.
    return {
      ...previous,
      party: { ...party, revision: event.revision },
      pendingSeek: { commandId: event.commandId, targetMs: event.positionMs },
    }
  }

  if (event.type === 'SeekResult') {
    if (previous.pendingSeek?.commandId !== event.commandId) return previous
    const positionMs = event.status === 'APPLIED' ? event.positionMs : current.positionMs
    return { ...previous, pendingSeek: undefined, party: { ...party, current: { ...current, positionMs } } }
  }

  return withProgress(previous, {
    ...previous, pendingSeek: undefined,
    party: { ...party, current: { ...current, positionMs: event.positionMs } },
  })
}

export class PendingOrder {
  private last?: { party: string; url: string; commandId: string }
  forLink(party: string, url: string) {
    if (this.last?.party !== party || this.last.url !== url) {
      this.last = { party, url, commandId: newCommandId() }
    }
    return { commandId: this.last.commandId, url }
  }
  clear() { this.last = undefined }
}
