package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*

internal data class Session(val token: String, val identity: Identity)
internal data class Saved(val party: Party, val lastSeen: Long)
internal const val SESSION_SECONDS = 180 * 24 * 60 * 60
internal const val PAIRING_MS = 10 * 60 * 1000L

/** All writes belonging to one command share a single transaction. */
internal interface RoomStore {
    fun <T> transaction(action: () -> T): T

    fun session(token: String, now: Long): Identity?
    fun createSession(user: Identity, now: Long): Session
    fun rename(profile: Profile)
    fun owners(now: Long): List<OwnerDevice>
    fun revoke(user: Identity)
    fun consumePairing(token: String, now: Long)
    fun pairedTv(): String?
    fun replaceTv(credential: String)

    fun load(): Saved?
    fun save(party: Party, now: Long)
    fun progress(partyId: String, position: Long, now: Long)
    fun heartbeat(partyId: String, now: Long)
    fun finish(partyId: String, now: Long, reason: String)
    fun result(partyId: String, item: Item, outcome: Outcome, now: Long)
    fun history(): List<History>
    fun results(partyId: String): List<ResultEntry>
    fun receipt(partyId: String, userId: String, key: String, signature: String): Ack?
    fun remember(actorId: String, key: String, signature: String, response: Ack)
}
