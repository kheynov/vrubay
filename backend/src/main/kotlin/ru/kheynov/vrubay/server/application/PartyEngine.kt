package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.core.*
import ru.kheynov.vrubay.server.data.parseYouTubeLink
import java.time.Clock
import java.time.Instant

private val keyPattern = Regex("[a-zA-Z0-9._:-]{1,128}")

/** One monitor serializes party decisions, commits and nonblocking publication, never network I/O. */
internal class PartyEngine(private val db: Storage, private val clock: Clock = Clock.systemUTC()) {
    private val connections = Connections()
    private val tv get() = connections.tv
    private var active: PartyState
    private var pairedTv = db.pairedTv()
    val sessions = SessionService(db, clock, ::closeSockets)
    private val history = HistoryService(db)
    val metadata = MetadataQueue()

    init {
        val saved = db.load()
        active = if (saved != null) {
            saved.party.decide(Input.Recovered(Instant.ofEpochMilli(saved.lastSeen)), context()).state
        } else {
            val since = db.lastArchiveTime()?.let(Instant::ofEpochMilli) ?: clock.instant()
            PartyState(PartyId(newId()), since)
        }
        db.transaction { db.save(active, clock.millis()) }
        clearIdleHistory()
        if (active.current != null || active.queue.isNotEmpty()) metadata.changed()
    }

    private fun context(online: Boolean = tv != null) =
        DecisionContext(clock.instant(), AttemptId(newId()), online,
            displayAvailable = connections.fullscreen != null,
            captionsAvailable = connections.captions == CaptionState.ON || connections.captions == CaptionState.OFF,
        )

    @Synchronized fun activeState() = active

    @Synchronized fun rename(session: Session, input: Guest): Identity {
        val user = sessions.authenticate(session.token).identity
        val profile = profileFor(user.profile.id, input)
        val author = profile.author()
        clearIdleHistory()
        val next = active.mapOrders { if (it.author.id == author.id) it.copy(author = author) else it }
        db.transaction {
            db.rename(profile)
            if (next != active) db.save(next, clock.millis())
        }
        active = next
        connections.publishState(next)
        closeSockets(user)
        return user.copy(profile = profile)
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

    @Synchronized private fun closeSockets(user: Identity) {
        connections.peers.filter { it.session.identity.profile.id == user.profile.id }.forEach(::disconnect)
    }

    @Synchronized fun played(partyId: String): List<ResultEntry> {
        clearIdleHistory()
        if (active.id.value != partyId) reject("party_closed", 409)
        return history.played(partyId)
    }

    @Synchronized fun archive(user: Identity): List<History> {
        clearIdleHistory()
        return history.archive(user)
    }

    @Synchronized fun results(user: Identity, partyId: String): List<ResultEntry> {
        clearIdleHistory()
        return history.results(user, partyId)
    }

    @Synchronized fun current(): Snapshot {
        clearIdleHistory()
        return connections.snapshot(active)
    }

    @Synchronized fun connect(session: Session): Peer {
        clearIdleHistory()
        val peer = Peer(session)
        if (session.identity.role != Role.TV) {
            sessions.authenticate(session.token)
            connections.peers.add(peer)
            peer.send(ServerMessage.State(connections.snapshot(active)))
            return peer
        }
        authenticateTv(session.token)
        val next = active.decide(Input.Connected, context(online = true)).state
        db.transaction { db.save(next, clock.millis()) }
        connections.replaceTv(peer)
        active = next
        connections.publishState(next)
        next.current?.let { peer.send(ServerMessage.Load(next.id.value, it.dto())) }
        return peer
    }

    @Synchronized fun disconnect(peer: Peer) {
        if (!connections.remove(peer)) return
        val next = active.decide(Input.Disconnected, context()).state
        db.transaction { db.save(next, clock.millis()) }
        active = next
        connections.publishState(next)
    }

    @Synchronized fun tick() {
        val now = clock.millis()
        connections.peers.filter { it !== tv && db.session(it.session.token, now) == null }.forEach(::disconnect)
        clearIdleHistory()
        active.takeIf { it.idleSince == null }?.let { db.heartbeat(it.id.value, now) }
    }

    private fun clearIdleHistory() {
        val party = active
        val deadline = party.historyDeadline() ?: return
        if (clock.instant() < deadline) return
        val next = party.copy(startedAt = deadline, revision = party.revision + 1)
        db.transaction {
            db.clearHistory()
            db.save(next, clock.millis())
        }
        active = next
        connections.publishState(next)
    }

    private fun persist(change: Transition, now: Long) {
        val id = change.state.id.value
        change.completed.forEach { db.result(id, it.order, it.result, now) }
        db.save(change.state, now)
    }

    private fun publish(previous: PartyState, change: Transition, transport: Transport? = null) {
        active = change.state
        connections.publish(previous, change, transport)
    }

    @Synchronized private fun mutate(
        user: Identity, partyId: String, key: String, payload: String,
        transport: Transport? = null, input: (Instant) -> Input,
    ): Ack {
        if (!keyPattern.matches(key)) reject("invalid_command_id")
        clearIdleHistory()
        val actor = user.profile.id
        val signature = digest(payload)
        val commandId = CommandId(key)
        db.receipt(partyId, actor, commandId, signature)?.let { return it }
        val previous = active.takeIf { it.id.value == partyId } ?: reject("party_closed", 409)
        val context = context()
        val command = input(context.now)
        val change = translateRules { previous.decide(command, context) }
        val response = Ack(partyId, change.state.revision, change.affected?.value)
        db.transaction {
            persist(change, context.now.toEpochMilli())
            db.remember(actor, commandId, signature, response)
        }
        publish(previous, change, transport)
        if (command is Input.Enqueue) metadata.changed()
        return response
    }

    @Synchronized fun applyTitle(videoId: String, title: String) {
        val party = active
        val next = party.mapOrders { if (it.media.externalId == videoId) it.copy(title = title) else it }
        if (party == next) return
        db.transaction { db.save(next, clock.millis()) }
        active = next
        connections.publishState(next)
    }

    fun enqueue(user: Identity, partyId: String, request: Request): Ack {
        val link = parseYouTubeLink(request.url)
        return mutate(user, partyId, request.commandId, "add:" + wire.encodeToString(request)) { now ->
            Input.Enqueue(Order(ItemId(newId()), Media(link.id, link.isLive), user.profile.author(), now))
        }
    }

    fun remove(user: Identity, partyId: String, itemId: String, key: String) =
        mutate(user, partyId, key, "remove:$itemId") { Input.Remove(ItemId(itemId), user.actor()) }

    fun edit(user: Identity, partyId: String, request: QueueAction) =
        mutate(user, partyId, request.commandId, "edit:" + wire.encodeToString(request)) { request.input(user) }

    fun playback(user: Identity, partyId: String, request: Transport) =
        mutate(user, partyId, request.commandId, "control:" + wire.encodeToString(request), request) { request.input() }

    @Synchronized fun event(peer: Peer, event: TvEvent) {
        if (peer !== tv) reject("tv_required", 403)
        clearIdleHistory()
        val previous = active.takeIf { it.id.value == event.partyId } ?: reject("party_closed", 409)
        val current = translateRules { previous.matching(ItemId(event.itemId), AttemptId(event.attemptId)) }
        val captions = when (event.type) {
            EventType.CaptionsOn -> CaptionState.ON
            EventType.CaptionsOff -> CaptionState.OFF
            EventType.CaptionsUnavailable -> CaptionState.UNAVAILABLE
            else -> null
        }
        if (captions != null) {
            if (connections.captions != captions) {
                connections.captions = captions
                connections.publishState(previous)
            }
            return
        }
        if (event.type == EventType.Fullscreen || event.type == EventType.Windowed) {
            val enabled = event.type == EventType.Fullscreen
            if (connections.fullscreen != enabled) {
                connections.fullscreen = enabled
                connections.publishState(previous)
            }
            return
        }
        if (event.type == EventType.SeekFailed || event.type == EventType.SeekApplied) {
            val pending = connections.pendingSeek ?: return
            if (event.commandId != pending.commandId) return
            if (event.type == EventType.SeekFailed) {
                connections.completeSeek(SeekStatus.FAILED, current.dto().positionMs)
                return
            }
            val progress = event.copy(type = EventType.Position).input()
            val next = translateRules { previous.decide(progress, context()).state }
            db.save(next, clock.millis())
            active = next
            connections.completeSeek(SeekStatus.APPLIED, checkNotNull(event.positionMs))
            connections.publishState(next)
            return
        }
        // Never restore a superseded seek after a disconnect. Only a tagged reply commits it.
        val input = event.input()
        val report = if (connections.pendingSeek == null) input else {
            if (event.type == EventType.Position) return
            input.copy(position = null)
        }
        val change = translateRules { previous.decide(report, context()) }
        val now = clock.millis()
        if (event.type == EventType.Position) {
            val next = change.state
            if (previous == next) return
            val progress = next.current?.timeline as? Timeline.OnDemand ?: return
            if (progress.length != (current.timeline as? Timeline.OnDemand)?.length) {
                db.save(next, now)
                active = next
                connections.publishState(next)
            } else {
                val position = progress.position.toMillis()
                db.progress(previous.id.value, position, now)
                active = next
                connections.broadcast(ServerMessage.Position(previous.id.value, event.itemId, event.attemptId, position))
            }
            return
        }
        db.transaction { persist(change, now) }
        publish(previous, change)
    }
}
