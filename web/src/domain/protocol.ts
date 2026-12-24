export type Identity = { role: 'GUEST' | 'OWNER'; profile: Profile }
export type Control = 'PLAY' | 'PAUSE' | 'SEEK' | 'SKIP' | 'FULLSCREEN' | 'SHOW_QUEUE'
export type Profile = { id: string; name: string; emoji: string }
export type QueueItem = { id: string; videoId: string; title?: string | null; author: Profile; createdAt: number }
export type Playback = {
  item: QueueItem
  attemptId: string
  reported: 'LOADING' | 'PLAYING' | 'PAUSED' | 'BLOCKED' | 'OFFLINE'
  desired: 'PLAY' | 'PAUSE'
  positionMs: number
  durationMs?: number | null
}
export type Party = {
  id: string
  startedAt: number
  idleSince: number | null
  revision: number
  current: Playback | null
  queue: QueueItem[]
}
export type Snapshot = { party: Party | null; tvOnline: boolean; fullscreen?: boolean; version: 1 }
export type HistoryEntry = {
  id: string; startedAt: number; endedAt: number; reason: string
  count: number; authors: number; avatars: string[]
}
export type ResultEntry = {
  item: QueueItem; at: number
  outcome: 'ENDED' | 'FAILED' | 'SKIPPED' | 'REMOVED' | 'INTERRUPTED' | 'CANCELLED'
}
export type OwnerDevice = { profile: Profile; pairedAt: number }
export type Ack = { itemId: string; partyId: string; revision: number }
export type AddRequest = { commandId: string; url: string }
export type Position = { type: 'Position'; partyId: string; itemId: string; attemptId: string; positionMs: number }
export type SeekRequested = {
  type: 'SeekRequested'
  partyId: string
  itemId: string
  attemptId: string
  commandId: string
  positionMs: number
  revision: number
}
export type GuestEvent =
  | { type: 'PartySnapshot'; snapshot: Snapshot }
  | Position
  | SeekRequested
  | { type: 'PartyFinished'; partyId: string; reason: string }
  | { type: 'RequestFailed'; itemId: string }
  | { type: 'Error'; error: string }
export type QueueEdit = 'MOVE' | 'NEXT' | 'NOW' | 'CLEAR'
export type VideoPreview = { title: string | null; channel: string | null }
