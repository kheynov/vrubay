package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.core.*

internal data class Session(val token: String, val identity: Identity) {
    override fun toString() = "Session(role=${identity.role})"
}
internal data class Saved(val party: PartyState, val lastSeen: Long)
internal const val SESSION_SECONDS = 180 * 24 * 60 * 60
internal const val PAIRING_MS = 10 * 60 * 1000L

/** All writes belonging to one command share a single transaction. */
internal interface Transactions {
    fun <T> transaction(action: () -> T): T
}

internal interface Sessions : Transactions {
    fun session(token: String, now: Long): Identity?
    fun createSession(user: Identity, now: Long): Session
    fun rename(profile: Profile)
    fun owners(now: Long): List<OwnerDevice>
    fun revoke(user: Identity)
    fun consumePairing(token: String, now: Long)
    fun pairedTv(): String?
    fun replaceTv(credential: String)
}

internal interface PartyStore : Transactions, Receipts {
    fun load(): Saved?
    fun save(party: PartyState, now: Long)
    fun progress(partyId: String, position: Long, now: Long)
    fun heartbeat(partyId: String, now: Long)
    fun finish(partyId: String, now: Long, reason: String)
    fun result(partyId: String, item: Order, outcome: ResultKind, now: Long)
}

internal interface HistoryReader {
    fun history(): List<History>
    fun results(partyId: String): List<ResultEntry>
}

internal interface Receipts {
    fun receipt(partyId: String, userId: String, key: CommandId, signature: String): Ack?
    fun remember(actorId: String, key: CommandId, signature: String, response: Ack)
}

internal interface Storage : PartyStore, Sessions, HistoryReader
