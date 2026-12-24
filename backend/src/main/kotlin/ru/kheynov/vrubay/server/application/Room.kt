package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.domain.*
import kotlinx.coroutines.channels.Channel
import java.time.Clock

private val keyPattern = Regex("[a-zA-Z0-9._:-]{1,128}")

/**
 * Single-room writer. All calls are short, synchronous and made on Dispatchers.IO.
 * No suspended network I/O under this lock. Publish only after a successful SQLite commit.
 */
internal class Room(private val db: RoomStore, private val clock: Clock = Clock.systemUTC()) {
    private val peers = mutableSetOf<Peer>()
    private var tv: Peer? = null
    private var fullscreen: Boolean? = null
    private var active: Party? = null
    private var pairedTv = db.pairedTv()

    init {
        db.load()?.let { saved ->
            val old = saved.party
            val restored = old.copy(
                revision = old.revision + 1,
                current = old.current?.copy(reported = PlayerState.OFFLINE),
                idleSince = old.idleSince ?: saved.lastSeen,
            )
            db.transaction { db.save(restored, clock.millis()) }
            active = restored
            expire()
        }
    }

    @Synchronized fun authenticate(token: String): Session {
        val user = db.session(token, clock.millis()) ?: reject("unauthorized", 401)
        return Session(token, user)
    }

    @Synchronized fun guest(profile: Guest, existing: String?): Session {
        val now = clock.millis()
        existing?.let { token -> db.session(token, now)?.let { return Session(token, it) } }
        val user = Identity(Role.GUEST, profileFor(newId(), profile))
        return db.transaction { db.createSession(user, now) }
    }

    @Synchronized fun rename(session: Session, input: Guest): Identity {
        val user = authenticate(session.token).identity
        val profile = profileFor(user.profile.id, input)
        fun renameItem(item: Item) = if (item.author.id == profile.id) item.copy(author = profile) else item
        val now = clock.millis()
        expire()
        val next = active?.mapItems(::renameItem)
        db.transaction {
            db.rename(profile)
            if (next != null && next != active) db.save(next, now)
        }
        active = next
        snapshot()
        closeSockets(user) // Refresh identity on the user's other tabs too.
        return user.copy(profile = profile)
    }

    @Synchronized fun devices(session: Session): List<OwnerDevice> {
        owner(authenticate(session.token).identity)
        return db.owners(clock.millis())
    }

    @Synchronized fun unpair(session: Session, id: String) {
        val profile = devices(session).find { it.profile.id == id }?.profile ?: reject("device_missing", 404)
        if (profile.id == session.identity.profile.id) reject("use_logout")
        logout(Identity(Role.OWNER, profile))
    }

    @Synchronized fun pair(token: String, existing: String?): Session {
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

    // A second device can take over only after the current player disconnects.
    @Synchronized fun registerTv(credential: String) {
        if (tv != null && tv?.session?.token != credential) reject("tv_busy", 409)
        if (pairedTv == credential) return
        db.replaceTv(credential)
        pairedTv = credential
    }

    @Synchronized fun authenticateTv(credential: String): Session {
        if (credential != pairedTv) reject("unauthorized", 401)
        return Session(credential, television)
    }

    @Synchronized fun logout(user: Identity) {
        db.transaction { db.revoke(user) }
        closeSockets(user)
    }

    private fun closeSockets(user: Identity) {
        peers.filter { it.session.identity.profile.id == user.profile.id }.forEach { disconnect(it) }
    }

    // Guests may see completed turns only while this very party is active.
    @Synchronized fun played(partyId: String): List<ResultEntry> {
        expire()
        if (active?.id != partyId) reject("party_closed", 409)
        return db.results(partyId).asReversed().filter {
            it.outcome == Outcome.ENDED || it.outcome == Outcome.SKIPPED || it.outcome == Outcome.INTERRUPTED
        }
    }

    @Synchronized fun history(user: Identity): List<History> {
        owner(user)
        expire()
        return db.history()
    }

    @Synchronized fun results(user: Identity, partyId: String): List<ResultEntry> {
        owner(user)
        return db.results(partyId)
    }

    private fun state() = Snapshot(active, tv != null, fullscreen = fullscreen)
    private fun broadcast(message: ServerMessage) = peers.forEach { it.send(message) }
    private fun snapshot() = broadcast(ServerMessage.State(state()))

    @Synchronized fun current(): Snapshot {
        expire()
        return state()
    }

    @Synchronized fun open(user: Identity): Snapshot {
        if (user.role != Role.TV) reject("tv_required", 403)
        expire()
        if (active == null) {
            val party = Party(newId(), clock.millis())
            db.transaction { db.save(party, party.startedAt) }
            active = party
            snapshot()
        }
        return state()
    }

    @Synchronized fun connect(session: Session): Peer {
        expire()
        val peer = Peer(session)
        if (session.identity.role != Role.TV) {
            authenticate(session.token)
            peers.add(peer)
            peer.send(ServerMessage.State(state()))
            return peer
        }
        if (session.token.isNotEmpty()) authenticateTv(session.token)
        // A reconnect takes ownership. Invalidate the previous attempt even for the same video.
        val next = active?.let { party ->
            val current = party.current
            val resumed = if (current != null) {
                party.copy(
                    current = current.copy(attemptId = newId(), reported = PlayerState.LOADING),
                    idleSince = party.idleSince ?: clock.millis(),
                )
            } else promote(party, online = true)
            resumed.copy(revision = party.revision + 1)
        }
        if (next != null) db.transaction { db.save(next, clock.millis()) }
        tv?.let { old -> peers.remove(old); old.outgoing.cancel() }
        tv = peer
        fullscreen = null
        peers.add(peer)
        active = next
        snapshot()
        next?.current?.let { peer.send(ServerMessage.Load(next.id, it)) }
        return peer
    }

    @Synchronized fun disconnect(peer: Peer) {
        peers.remove(peer)
        peer.outgoing.close()
        if (tv !== peer) return
        tv = null
        fullscreen = null
        active?.let { party ->
            val now = clock.millis()
            val next = party.copy(
                revision = party.revision + 1,
                current = party.current?.copy(reported = PlayerState.OFFLINE),
                idleSince = party.idleSince ?: now,
            )
            db.transaction { db.save(next, now) }
            active = next
        }
        snapshot()
    }

    @Synchronized fun tick() {
        val now = clock.millis()
        peers.filter { it !== tv && db.session(it.session.token, now) == null }.forEach(::disconnect)
        expire()
        // Record a bounded estimate for loss of the server while actually playing.
        active?.takeIf { it.idleSince == null }?.let { db.heartbeat(it.id, now) }
    }

    private fun expire() {
        val party = active ?: return
        val since = party.idleSince ?: return
        if (clock.millis() >= since + IDLE_MS) {
            val change = end(party, "IDLE")
            db.transaction { persist(change, since + IDLE_MS) }
            publish(party, change)
        }
    }

    private fun persist(change: Change, now: Long) {
        val party = change.party
        change.results.forEach { db.result(party.id, it.item, it.outcome, now) }
        if (change.finishReason == null) db.save(party, now)
        else db.finish(party.id, now, change.finishReason)
    }

    private fun publish(previous: Party, change: Change) {
        val next = change.party
        active = next.takeIf { change.finishReason == null }
        if (active?.current == null) fullscreen = null
        if (change.finishReason != null) {
            tv?.send(ServerMessage.Stop(previous.id))
            broadcast(ServerMessage.Finished(previous.id, change.finishReason))
        } else if (next.current?.attemptId != previous.current?.attemptId) {
            tv?.send(next.current?.let { ServerMessage.Load(next.id, it) } ?: ServerMessage.Stop(next.id))
        } else if (change.transport != null) {
            val command = change.transport
            tv?.send(ServerMessage.Command(previous.id, command))
            if (command.action == Control.SEEK) {
                // Publish before the snapshot of this revision. Older TVs only know PlaybackCommand.
                val seek = ServerMessage.SeekRequested(
                    next.id, command.itemId, command.attemptId, command.commandId,
                    checkNotNull(command.positionMs), next.revision,
                )
                peers.forEach { if (it !== tv) it.send(seek) }
            }
        }
        change.results.firstOrNull { it.outcome == Outcome.FAILED }?.item?.let { item ->
            peers.filter { it.session.identity.profile.id == item.author.id }
                .forEach { it.send(ServerMessage.Failure(item.id)) }
        }
        snapshot()
    }

    // Idempotency is scoped to an actor and a party, not to the YouTube ID.
    @Synchronized private fun mutate(
        user: Identity, partyId: String, key: String, payload: String,
        apply: (Party, Long) -> Change,
    ): Ack {
        if (!keyPattern.matches(key)) reject("invalid_command_id")
        expire()
        val actor = user.profile.id
        val signature = digest(payload)
        db.receipt(partyId, actor, key, signature)?.let { return it }
        val previous = active?.takeIf { it.id == partyId } ?: reject("party_closed", 409)
        val now = clock.millis()
        val (change, response) = db.transaction {
            val proposed = apply(previous, now)
            val change = proposed.copy(party = proposed.party.copy(revision = previous.revision + 1))
            persist(change, now)
            val response = Ack(partyId, change.party.revision, change.itemId)
            db.remember(actor, key, signature, response)
            change to response
        }
        publish(previous, change)
        return response
    }

    val pendingTitles = Channel<String>(capacity = 64)

    @Synchronized fun applyTitle(videoId: String, title: String) {
        val party = active ?: return
        fun label(item: Item) = if (item.videoId == videoId) item.copy(title = title) else item
        val next = party.mapItems(::label)
        if (party == next) return
        db.transaction { db.save(next, clock.millis()) }
        active = next
        // This is not a new attempt or a queue edit.
        snapshot()
    }

    fun enqueue(user: Identity, partyId: String, request: Request): Ack {
        val videoId = youtubeId(request.url)
        return mutate(user, partyId, request.commandId, "add:" + wire.encodeToString(request)) { party, now ->
            val item = Item(newId(), videoId, user.profile, now)
            pendingTitles.trySend(videoId)
            val added = party.copy(queue = party.queue + item, idleSince = party.idleSince?.let { now })
            Change(promote(added, online = tv != null), item.id)
        }
    }

    fun remove(user: Identity, partyId: String, itemId: String, key: String) =
        mutate(user, partyId, key, "remove:$itemId") { party, _ -> removeItem(party, user, itemId) }

    fun finish(user: Identity, partyId: String, request: Finish): Ack {
        owner(user)
        if (!request.confirm) reject("confirmation_required")
        return mutate(user, partyId, request.commandId, "finish") { party, _ -> end(party, "OWNER") }
    }

    fun edit(user: Identity, partyId: String, request: QueueAction): Ack {
        if (user.role != Role.GUEST || request.action != Edit.NOW) owner(user)
        return mutate(user, partyId, request.commandId, "edit:" + wire.encodeToString(request)) { party, now ->
            editQueue(party, request, tv != null, now)
        }
    }

    fun playback(user: Identity, partyId: String, request: Transport) =
        mutate(user, partyId, request.commandId, "control:" + wire.encodeToString(request)) { party, now ->
            controlPlayback(party, request, tv != null, fullscreen != null, now)
        }

    @Synchronized fun event(peer: Peer, event: TvEvent) {
        if (peer !== tv) reject("tv_required", 403)
        expire()
        val previous = active?.takeIf { it.id == event.partyId } ?: reject("party_closed", 409)
        val current = matching(previous, event.itemId, event.attemptId)
        if (event.type == EventType.Fullscreen || event.type == EventType.Windowed) {
            val enabled = event.type == EventType.Fullscreen
            if (fullscreen != enabled) {
                fullscreen = enabled
                snapshot()
            }
            return
        }
        val now = clock.millis()
        val duration = event.durationMs?.takeIf { it in 1..MAX_POSITION_MS } ?: current.durationMs
        val updated = current.copy(
            positionMs = event.positionMs?.let(::checkPosition) ?: current.positionMs,
            durationMs = duration,
        )
        if (event.type == EventType.Position) {
            val position = checkPosition(event.positionMs)
            if (current == updated) return
            val next = previous.copy(current = updated)
            if (duration != current.durationMs) {
                db.save(next, now)
                active = next
                snapshot()
                return
            }
            db.progress(previous.id, position, now)
            active = next
            broadcast(ServerMessage.Position(previous.id, event.itemId, event.attemptId, position))
            return
        }
        val party = previous.copy(revision = previous.revision + 1)
        val change = playbackEvent(party, updated, event.type, now)
        db.transaction { persist(change, now) }
        publish(previous, change)
    }
}
