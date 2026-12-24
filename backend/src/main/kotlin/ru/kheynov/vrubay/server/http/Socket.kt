package ru.kheynov.vrubay.server.http

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.application.PartyEngine
import ru.kheynov.vrubay.server.application.ProblemException
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.serialization.SerializationException

internal suspend fun DefaultWebSocketServerSession.sync(config: Config, room: PartyEngine) {
    if (call.request.queryParameters["version"] != PROTOCOL_VERSION.toString()) {
        close(CloseReason(CloseReason.Codes.PROTOCOL_ERROR, "protocol_version"))
        return
    }
    val peer = try {
        val session = call.actor(config, room)
        withContext(NonCancellable + Dispatchers.IO) { room.connect(session) }
    } catch (e: ProblemException) {
        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, e.error))
        return
    }
    val writer = launch {
        try {
            for (event in peer.outgoing) {
                send(Frame.Text(wire.encodeToString<ServerMessage>(event)))
            }
        } finally {
            close(CloseReason(CloseReason.Codes.NORMAL, "session ended"))
        }
    }
    try {
        for (frame in incoming) {
            if (frame !is Frame.Text || peer.session.identity.role != Role.TV) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "tv_events_only"))
                break
            }
            try {
                val event = wire.decodeFromString<TvEvent>(frame.readText())
                withContext(Dispatchers.IO) { room.event(peer, event) }
            } catch (e: SerializationException) {
                peer.send(ServerMessage.Error("invalid_event"))
            } catch (e: ProblemException) {
                peer.send(ServerMessage.Error(e.error))
            }
        }
    } finally {
        writer.cancel()
        withContext(NonCancellable + Dispatchers.IO) { room.disconnect(peer) }
    }
}
