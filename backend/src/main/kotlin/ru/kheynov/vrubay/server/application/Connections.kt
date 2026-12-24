package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.core.*

/** Only accessed by the single writer. A failed enqueue disconnects the slow peer. */
internal class Connections {
    val peers = mutableSetOf<Peer>()
    var tv: Peer? = null
        private set
    var fullscreen: Boolean? = null
    var captions: CaptionState? = null
    var pendingSeek: ServerMessage.SeekRequested? = null
        private set

    fun completeSeek(status: SeekStatus, position: Long) {
        val seek = pendingSeek ?: return
        pendingSeek = null
        val result = ServerMessage.SeekResult(seek.partyId, seek.itemId, seek.attemptId, seek.commandId, status, position)
        peers.forEach { if (it !== tv) it.send(result) }
    }

    fun replaceTv(peer: Peer) {
        tv?.let { old -> peers.remove(old); old.outgoing.cancel() }
        tv = peer
        fullscreen = null
        captions = null
        pendingSeek = null
        peers.add(peer)
    }

    fun remove(peer: Peer): Boolean {
        peers.remove(peer)
        peer.outgoing.close()
        if (tv !== peer) return false
        tv = null
        fullscreen = null
        captions = null
        pendingSeek = null
        return true
    }

    fun broadcast(message: ServerMessage) = peers.forEach { it.send(message) }
    fun snapshot(state: PartyState) = Snapshot(state.dto(), tv != null, fullscreen = fullscreen, captions = captions)
    fun publishState(state: PartyState) = broadcast(ServerMessage.State(snapshot(state)))

    fun publish(previous: PartyState, transition: Transition, command: Transport?) {
        val next = transition.state
        val partyId = previous.id.value
        if (next.current == null) fullscreen = null
        if (next.current?.id != previous.current?.id) captions = null
        if (next.current?.id != previous.current?.id || next.current?.observed == Observed.BLOCKED ||
            next.current?.timeline is Timeline.Live) {
            completeSeek(SeekStatus.FAILED, previous.current?.dto()?.positionMs ?: 0L)
        }
        if (next.current?.id != previous.current?.id) {
            tv?.send(next.current?.let { ServerMessage.Load(partyId, it.dto()) } ?: ServerMessage.Stop(partyId))
        } else if (transition.sendToPlayer != null) {
            checkNotNull(command)
            tv?.send(ServerMessage.Command(partyId, command))
            if (command.action == Control.SEEK) {
                val seek = ServerMessage.SeekRequested(
                    partyId, command.itemId, command.attemptId, command.commandId,
                    checkNotNull(command.positionMs), next.revision,
                )
                completeSeek(SeekStatus.SUPERSEDED, previous.current?.dto()?.positionMs ?: 0L)
                pendingSeek = seek
                peers.forEach { if (it !== tv) it.send(seek) }
            }
        }
        transition.completed.filter { it.result == ResultKind.FAILED }.forEach { (order) ->
            peers.filter { it.session.identity.profile.id == order.author.id.value }
                .forEach { it.send(ServerMessage.Failure(order.id.value)) }
        }
        publishState(next)
    }
}
