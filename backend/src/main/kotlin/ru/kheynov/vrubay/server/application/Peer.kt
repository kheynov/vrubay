package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*
import kotlinx.coroutines.channels.Channel

internal val television = Identity(Role.TV, Profile("tv", "ТВ", "📺"))

internal class Peer(val session: Session) {
    val outgoing = Channel<ServerMessage>(64)
    fun send(message: ServerMessage) {
        // Never block the room behind a slow device. It can reconnect for a fresh snapshot.
        if (outgoing.trySend(message).isFailure) outgoing.close()
    }
}
