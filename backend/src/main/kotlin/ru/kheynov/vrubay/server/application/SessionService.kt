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

    fun devices(session: Session): List<OwnerDevice> {
        owner(authenticate(session.token).identity)
        return db.owners(clock.millis())
    }

    fun unpair(session: Session, id: String) {
        val profile = devices(session).find { it.profile.id == id }?.profile ?: reject("device_missing", 404)
        if (profile.id == session.identity.profile.id) reject("use_logout")
        logout(Identity(Role.OWNER, profile))
    }

    fun pair(token: String, existing: String?): Session {
        val now = clock.millis()
        val old = existing?.let { db.session(it, now) }
        val profile = old?.profile ?: Profile(newId(), "Владелец", "🏠")
        val session = db.transaction {
            db.consumePairing(token, now)
            db.createSession(Identity(Role.OWNER, profile), now)
        }
        old?.let { closeSockets(it) }
        return session
    }

    fun logout(user: Identity) {
        db.transaction { db.revoke(user) }
        closeSockets(user)
    }

}
