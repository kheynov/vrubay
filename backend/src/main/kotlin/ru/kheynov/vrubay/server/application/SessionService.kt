package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*
import java.time.Clock

internal class SessionService(
    private val db: Sessions,
    private val clock: Clock,
    private val closeSockets: (Identity) -> Unit,
) {
    fun authenticate(token: String): Session {
        val user = db.session(token, clock.millis()) ?: reject("unauthorized", 401)
        return Session(token, user)
    }

    fun guest(profile: Guest, existing: String?): Session {
        val now = clock.millis()
        existing?.let { token -> db.session(token, now)?.let { return Session(token, it) } }
        val user = Identity(Role.GUEST, profileFor(newId(), profile))
        return db.transaction { db.createSession(user, now) }
    }

    fun logout(user: Identity) {
        db.transaction { db.revoke(user) }
        closeSockets(user)
    }
}
