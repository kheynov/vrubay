import { useConnection } from './useConnection.ts'
import { useFeedback } from './useFeedback.ts'
import { useCommands } from './useCommands.ts'

export function useParty() {
  const feedback = useFeedback()
  const connection = useConnection(feedback.setNotice)
  const actions = useCommands(connection, feedback)
  const { user, snapshot, live, unreachable, reconnect } = connection
  const { notice, setNotice } = feedback
  const { busy, control, seek, edit, remove, add, saveProfile, logout, unpair, canUndo, undoOrder } = actions
  const party = snapshot?.party
  const tvOnline = snapshot?.tvOnline === true
  const profile = { user, live, busy, saveProfile, logout, unpair, setNotice }
  const history = { user, party, tvOnline, live, busy, add }
  const partyPage = {
    order: { party, user, live, busy, tvOnline, add, setNotice },
    queue: { user, disabled: busy || !live, tvOnline, edit, remove },
    playback: {
      connected: live && tvOnline, busy, profileId: user?.profile.id,
      pendingMs: snapshot?.pendingSeek?.targetMs, fullscreen: snapshot?.fullscreen,
      captions: snapshot?.captions, control, seek,
    },
  }
  return { user, live, tvOnline, unreachable, reconnect, busy, notice, setNotice, canUndo, undoOrder,
    profile, history, partyPage }
}

type App = ReturnType<typeof useParty>
export type PartyPageModel = App['partyPage']
export type ProfileModel = App['profile']
export type HistoryModel = App['history']
