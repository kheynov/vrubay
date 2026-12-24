import { newCommandId } from '../platform/commandId.ts'
import type { Ack, AddRequest, Control, Party, Playback, QueueEdit, VideoPreview } from '../domain/protocol.ts'
import { api } from './api.ts'

const partyPath = (id: string) => '/parties/' + id
const remove = (path: string) => api<void>(path, undefined, newCommandId())

export const history = {
  archive: '/history',
  results: (id: string) => '/history/' + id,
  recent: (id: string) => partyPath(id) + '/history',
}

export const account = {
  devices: '/owner/devices',
  save: (editing: boolean, name: string, emoji: string) =>
    api(editing ? '/sessions/profile' : '/sessions/guest', { name: name.trim(), emoji }),
  unpair: (id: string) => remove('/owner/devices/' + id),
  logout: () => api('/sessions/logout', {}),
}

export const partyApi = {
  preview: (id: string) => api<VideoPreview>('/videos/' + id + '/preview'),
  enqueue: (id: string, input: AddRequest) => api<Ack>(partyPath(id) + '/requests', input),
  remove: (id: string, itemId: string) => remove(partyPath(id) + '/items/' + itemId),
  edit: (party: Party, action: QueueEdit, itemId?: string, index?: number) =>
    api(partyPath(party.id) + '/queue-actions', {
      action, itemId, index, queueRevision: party.queueRevision, commandId: newCommandId(),
      confirm: action === 'NOW' || action === 'CLEAR',
    }),
  control: (id: string, current: Playback, action: Control, positionMs?: number, commandId: string = newCommandId()) =>
    api(partyPath(id) + '/playback', {
      itemId: current.item.id, attemptId: current.attemptId, action, commandId, positionMs,
    }),
  finish: (id: string) => api(partyPath(id) + '/finish', { confirm: true, commandId: newCommandId() }),
}
