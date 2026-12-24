package ru.kheynov.vrubay.server

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.application.*
import ru.kheynov.vrubay.server.data.Database
import ru.kheynov.vrubay.server.domain.*
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.*

private class TestClock : Clock() {
    var now = 1_800_000_000_000L
    override fun instant(): Instant = Instant.ofEpochMilli(now)
    override fun getZone() = ZoneOffset.UTC
    override fun withZone(zone: java.time.ZoneId): Clock = error("UTC only")
}

internal const val VIDEO = "https://youtu.be/kXYiU_JCYtU?si=share"
internal fun tvSession() = Session("", television)
internal fun event(party: Party, type: EventType, ms: Long? = null): TvEvent {
    val p = checkNotNull(party.current)
    return TvEvent(type, party.id, p.item.id, p.attemptId, ms)
}

class RoomTest {
    private val dir = Files.createTempDirectory("vrubay-room-")
    private val path = dir.resolve("test.sqlite")
    private var db = Database(path)
    private val clock = TestClock()
    private var room = Room(db, clock)
    private val guest = room.guest(Guest("Дима", "🦊"), null)
    private val other = room.guest(Guest("Дима", "🦊"), null)
    private val owner = room.pair(db.issuePairing(clock.now), null).identity
    private val party get() = checkNotNull(room.current().party)

    @AfterTest fun close() {
        db.close()
        dir.toFile().deleteRecursively()
    }

    private fun restart() {
        db.close()
        db = Database(path)
        room = Room(db, clock)
    }

    private fun failure(code: String, action: () -> Unit) {
        assertEquals(code, assertFailsWith<ProblemException> { action() }.error)
    }

    private fun add(key: String, user: Identity = guest.identity) =
        room.enqueue(user, party.id, Request(key, VIDEO))

    private fun start(): Peer {
        room.open(television)
        return room.connect(tvSession())
    }

    @Test fun tvRegistersWithoutOwnerAndCannotDisplaceAnotherLivePlayer() {
        failure("unauthorized") { room.authenticateTv("device") }
        room.registerTv("device")
        val session = room.authenticateTv("device")
        val first = room.connect(session)
        room.registerTv("device")
        failure("tv_busy") { room.registerTv("other") }
        val again = room.connect(session)
        room.disconnect(first)
        assertTrue(room.current().tvOnline)
        failure("tv_busy") { room.registerTv("other") }
        room.disconnect(again)
        room.registerTv("other")
        failure("unauthorized") { room.connect(session) }
        restart()
        failure("unauthorized") { room.authenticateTv("device") }
        assertEquals(Role.TV, room.authenticateTv("other").identity.role)
    }

    @Test fun acceptedSeeksReachBothBrowsersInOrderButOnlyCommandsReachTheTv() {
        val tv = start()
        add("clip")
        room.event(tv, event(party, EventType.Started, 1000))
        val current = party.current!!
        val phones = listOf(room.connect(guest), room.connect(other))
        fun Peer.next() = outgoing.tryReceive().getOrThrow()
        while (tv.outgoing.tryReceive().isSuccess) { /* Initial state and load. */ }
        phones.forEach { assertIs<ServerMessage.State>(it.next()) }

        val first = Transport("a", current.item.id, current.attemptId, Control.SEEK, 30000)
        val second = first.copy(commandId = "b", positionMs = 90000)
        val a = room.playback(guest.identity, party.id, first)
        val b = room.playback(other.identity, party.id, second)
        assertEquals(a.revision + 1, b.revision)
        assertEquals(a, room.playback(guest.identity, party.id, first))
        failure("stale_item") {
            room.playback(other.identity, party.id, second.copy(commandId = "c", attemptId = "old"))
        }

        for ((cmd, ack) in listOf(first to a, second to b)) {
            assertEquals(ServerMessage.Command(party.id, cmd), tv.next())
            val state = assertIs<ServerMessage.State>(tv.next())
            assertEquals(ack.revision, state.snapshot.party!!.revision)
            assertEquals(1000L, state.snapshot.party!!.current!!.positionMs)
            phones.forEach { phone ->
                assertEquals(ServerMessage.SeekRequested(
                    party.id, cmd.itemId, cmd.attemptId, cmd.commandId, cmd.positionMs!!, ack.revision,
                ), phone.next())
                assertEquals(state, phone.next())
            }
        }
        (phones + tv).forEach { assertTrue(it.outgoing.tryReceive().isFailure) }
        room.event(tv, event(party, EventType.Position, 90200))
        phones.forEach { assertEquals(90200L, assertIs<ServerMessage.Position>(it.next()).positionMs) }
    }

    @Test fun displayModeRequiresLiveTvAndAcknowledgementForTheCurrentAttempt() {
        val tv = start()
        add("first")
        val initial = party
        val current = initial.current!!
        val show = Transport("cinema", current.item.id, current.attemptId, Control.FULLSCREEN)
        assertFalse(wire.encodeToString(room.current()).contains("fullscreen"))
        failure("display_unavailable") { room.playback(guest.identity, party.id, show) }
        room.event(tv, event(party, EventType.Windowed))
        val ack = room.playback(guest.identity, party.id, show)
        assertEquals(false, room.current().fullscreen)
        room.event(tv, event(party, EventType.Fullscreen))
        assertEquals(true, room.current().fullscreen)
        assertEquals(current, party.current)
        assertEquals(initial.idleSince, party.idleSince)
        assertEquals(ack, room.playback(guest.identity, party.id, show))
        room.event(tv, event(party, EventType.Windowed))
        assertEquals(false, room.current().fullscreen)
        assertEquals(ack.revision, party.revision)
        room.disconnect(tv)
        assertNull(room.current().fullscreen)
        val again = room.connect(tvSession())
        failure("stale_item") { room.event(again, event(initial, EventType.Fullscreen)) }
        assertNull(room.current().fullscreen)
        room.event(again, event(party, EventType.Fullscreen))
        room.event(again, event(party, EventType.Ended))
        assertNull(room.current().fullscreen)
    }

    @Test fun newestTurnsFirstAndReplayCreatesANewOrderWithoutCuttingInLine() {
        val tv = start()
        val id = party.id
        val first = add("first")
        val skip = add("skip")
        add("broken")
        add("now")
        val removed = add("removed")
        room.remove(guest.identity, id, removed.itemId!!, "remove")
        assertTrue(room.played(id).isEmpty())
        room.event(tv, event(party, EventType.Ended))
        val second = party.current!!
        room.playback(guest.identity, id, Transport("next", second.item.id, second.attemptId, Control.SKIP))
        room.event(tv, event(party, EventType.Failed))
        val current = party.current
        val waiting = add("waiting")
        val played = room.played(id)
        assertEquals(listOf(skip.itemId, first.itemId), played.map { it.item.id })
        val repeat = Request("again", "https://youtu.be/" + played.last().item.videoId)
        val ack = room.enqueue(other.identity, id, repeat)
        assertEquals(ack, room.enqueue(other.identity, id, repeat))
        assertNotEquals(first.itemId, ack.itemId)
        assertEquals(current, party.current)
        assertEquals(listOf(waiting.itemId, ack.itemId), party.queue.map { it.id })
        assertEquals(other.identity.profile, party.queue.last().author)
        restart()
        assertEquals(played, room.played(id))
    }

    @Test fun metadataDoesNotChangeTheAttemptOrRevision() {
        start()
        add("first")
        add("again")
        val playing = party.current!!
        val revision = party.revision
        room.applyTitle(playing.item.videoId, "Track")
        assertEquals(revision, party.revision)
        assertEquals(playing.attemptId, party.current!!.attemptId)
        assertEquals("Track", party.current!!.item.title)
        restart()
        assertEquals("Track", party.queue.single().title)
    }

    @Test fun onePartyAndNoIdentityByDisplayName() {
        assertNull(room.current().party)
        failure("tv_required") { room.open(guest.identity) }
        val id = room.open(television).party!!.id
        assertEquals(id, room.open(television).party!!.id)
        val a = add("1")
        assertEquals(a, add("1"))
        val b = add("1", other.identity)
        assertNotEquals(a.itemId, b.itemId)
        assertEquals(listOf(a.itemId, b.itemId), party.queue.map { it.id })
        failure("command_id_reused") { room.enqueue(guest.identity, id, Request("1", "https://youtu.be/eVTXPUF4Oz4")) }
        failure("not_author") { room.remove(other.identity, id, a.itemId!!, "2") }
        room.remove(guest.identity, id, a.itemId!!, "2")
        assertEquals(b.itemId, party.queue.single().id)
        failure("owner_required") { room.history(other.identity) }
        failure("owner_required") { room.finish(guest.identity, id, Finish("f", true)) }
    }

    @Test fun restartRestoresPausedItemOrderReceiptsPositionAndAuthor() {
        val tv = start()
        val a = add("a")
        val b = add("b", other.identity)
        val c = add("c")
        val playing = party
        room.event(tv, event(playing, EventType.Started))
        room.event(tv, event(playing, EventType.Position, 17536))
        room.event(tv, event(playing, EventType.Paused))
        val since = party.idleSince
        restart()
        assertFalse(room.current().tvOnline)
        assertEquals(guest, room.authenticate(guest.token))
        assertEquals(playing.id, party.id)
        assertEquals(since, party.idleSince)
        assertEquals(a, add("a"))
        assertEquals(a.itemId, party.current!!.item.id)
        assertEquals(17536L, party.current!!.positionMs)
        assertEquals(listOf(b.itemId, c.itemId), party.queue.map { it.id })
        assertEquals(other.identity.profile, party.queue.first().author)
        val tv2 = room.connect(tvSession())
        assertNotEquals(playing.current!!.attemptId, party.current!!.attemptId)
        assertEquals(Desired.PAUSE, party.current!!.desired)
        assertIs<ServerMessage.State>(tv2.outgoing.tryReceive().getOrThrow())
        val load = assertIs<ServerMessage.Load>(tv2.outgoing.tryReceive().getOrThrow())
        assertEquals(17536, load.playback.positionMs)
        failure("stale_item") { room.event(tv2, event(playing, EventType.Ended)) }
    }

    @Test fun positionTickSurvivesProcessRestartButCannotLeakIntoNextVideo() {
        val tv = start()
        add("1")
        val second = add("2")
        room.event(tv, event(party, EventType.Started))
        room.event(tv, event(party, EventType.Position, 31234))
        restart()
        assertEquals(31234L, party.current!!.positionMs)
        val newTv = room.connect(tvSession())
        room.event(newTv, event(party, EventType.Ended))
        restart()
        assertEquals(second.itemId, party.current!!.item.id)
        assertEquals(0L, party.current!!.positionMs)
    }

    @Test fun skipRaceAndLateEndedAdvanceOnlyOnce() {
        val tv = start()
        add("1")
        val second = add("2")
        val third = add("3")
        val old = party
        val p = old.current!!
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val tasks = listOf(guest, other).map { actor ->
                pool.submit<String> {
                    go.await()
                    try {
                        room.playback(actor.identity, old.id, Transport("skip", p.item.id, p.attemptId, Control.SKIP))
                        "ok"
                    } catch (e: ProblemException) { e.error }
                }
            }
            go.countDown()
            assertEquals(listOf("ok", "stale_item"), tasks.map { it.get() }.sorted())
        } finally { pool.shutdownNow() }
        failure("stale_item") { room.event(tv, event(old, EventType.Ended)) }
        assertEquals(second.itemId, party.current!!.item.id)
        assertEquals(third.itemId, party.queue.single().id)
        room.event(tv, event(party, EventType.Ended))
        room.event(tv, event(party, EventType.Ended))
        assertNull(party.current)
        assertTrue(party.queue.isEmpty())
        assertNotNull(party.idleSince)
    }

    @Test fun disconnectAndTakeoverFenceOldEvents() {
        val tv = start()
        add("1")
        val old = party
        val newer = room.connect(tvSession())
        room.disconnect(tv)
        assertTrue(room.current().tvOnline)
        failure("tv_required") { room.event(tv, event(old, EventType.Ended)) }
        failure("stale_item") { room.event(newer, event(old, EventType.Ended)) }
        room.event(newer, event(party, EventType.Started))
        clock.now += IDLE_MS * 2
        room.tick()
        assertNull(party.idleSince)
        room.disconnect(newer)
        val position = party.current!!
        failure("tv_offline") {
            room.playback(guest.identity, party.id, Transport("no", position.item.id, position.attemptId, Control.PLAY))
        }
        clock.now += 40 * 60_000
        add("2")
        val deadline = clock.now + IDLE_MS
        clock.now = deadline - 1
        restart()
        assertNotNull(room.current().party)
        clock.now = deadline
        room.tick()
        assertNull(room.current().party)
        assertEquals("IDLE", room.history(owner).single().reason)
        assertEquals(2, room.results(owner, old.id).size)
        assertNotEquals(old.id, room.open(television).party!!.id)
        assertTrue(party.queue.isEmpty())
        failure("party_closed") { room.enqueue(guest.identity, old.id, Request("late", VIDEO)) }
    }

    @Test fun pausedTimeSurvivesRepeatedConnectionsAndColdStart() {
        val tv = start()
        add("1")
        room.event(tv, event(party, EventType.Started))
        clock.now += 1000
        room.event(tv, event(party, EventType.Paused))
        val pausedAt = clock.now
        clock.now += IDLE_MS / 2
        room.disconnect(tv)
        room.open(television)
        room.connect(tvSession())
        assertEquals(pausedAt, party.idleSince)
        clock.now += IDLE_MS / 2
        restart()
        assertNull(room.current().party)
    }

    @Test fun crashWhilePlayingUsesLastHeartbeat() {
        val tv = start()
        add("1")
        room.event(tv, event(party, EventType.Started))
        clock.now += IDLE_MS
        room.tick()
        clock.now += IDLE_MS - 100
        restart()
        assertEquals(PlayerState.OFFLINE, party.current!!.reported)
        clock.now += 100
        assertNull(room.current().party)
    }

    @Test fun pairIsSingleUseTimeLimitedAndRotatesCredentials() {
        val expired = db.issuePairing(clock.now)
        clock.now += PAIRING_MS
        failure("pairing_invalid") { room.pair(expired, null) }
        val code = db.issuePairing(clock.now)
        val admin = room.pair(code, guest.token)
        assertEquals(guest.identity.profile, admin.identity.profile)
        assertEquals(Role.OWNER, admin.identity.role)
        assertNotEquals(guest.token, admin.token)
        failure("unauthorized") { room.authenticate(guest.token) }
        failure("pairing_invalid") { room.pair(code, null) }
        restart()
        assertEquals(admin, room.authenticate(admin.token))
        room.logout(admin.identity)
        failure("unauthorized") { room.authenticate(admin.token) }
    }

    @Test fun guestCanPlayAnyoneNextImmediatelyWithoutReorderingTheRest() {
        val tv = start()
        val previous = add("current")
        val first = add("first")
        val chosen = add("chosen", other.identity)
        val last = add("last")
        val id = party.id
        val old = party
        val request = QueueAction("now", party.revision, Edit.NOW, chosen.itemId, confirm = true)
        val ack = room.edit(guest.identity, id, request)
        assertEquals(ack, room.edit(guest.identity, id, request))
        assertEquals(chosen.itemId, ack.itemId)
        assertEquals(chosen.itemId, party.current!!.item.id)
        assertEquals(other.identity.profile, party.current!!.item.author)
        assertEquals(Desired.PLAY, party.current!!.desired)
        assertEquals(0L, party.current!!.positionMs)
        assertEquals(listOf(first.itemId, last.itemId), party.queue.map { it.id })
        val interrupted = room.played(id).single()
        assertEquals(previous.itemId, interrupted.item.id)
        assertEquals(Outcome.INTERRUPTED, interrupted.outcome)
        failure("stale_item") { room.event(tv, event(old, EventType.Ended)) }
        failure("stale_revision") { room.edit(other.identity, id, request.copy(itemId = last.itemId)) }
        room.event(tv, event(party, EventType.Ended))
        assertEquals(first.itemId, party.current!!.item.id)
        assertEquals(last.itemId, party.queue.single().id)
    }

    @Test fun playNowIsNotAGeneralQueueEditPermission() {
        val tv = start()
        add("current")
        val item = add("next")
        val id = party.id
        val request = QueueAction("now", party.revision, Edit.NOW, item.itemId, confirm = true)
        for (action in listOf(Edit.MOVE, Edit.NEXT, Edit.CLEAR)) {
            failure("owner_required") { room.edit(guest.identity, id, request.copy(action = action)) }
        }
        failure("owner_required") { room.edit(television, id, request) }
        room.disconnect(tv)
        val offline = party
        failure("tv_offline") { room.edit(guest.identity, id, request.copy(revision = offline.revision)) }
        assertEquals(offline, party)
        assertTrue(room.played(id).isEmpty())
    }

    @Test fun ownerCanReorderInterruptClearAndFinishWithHistory() {
        start()
        val first = add("1")
        val second = add("2")
        val third = add("3")
        val id = party.id
        val next = QueueAction("next", party.revision, Edit.NEXT, third.itemId)
        failure("owner_required") { room.edit(guest.identity, id, next) }
        room.edit(owner, id, next)
        assertEquals(third.itemId, party.queue.first().id)
        failure("stale_revision") { room.edit(owner, id, next.copy(commandId = "stale")) }
        room.edit(owner, id, QueueAction("move", party.revision, Edit.MOVE, third.itemId, index = 1))
        assertEquals(first.itemId, party.current!!.item.id)
        assertEquals(second.itemId, party.queue.first().id)
        room.edit(owner, id, QueueAction("now", party.revision, Edit.NOW, second.itemId, confirm = true))
        assertEquals(second.itemId, party.current!!.item.id)
        room.edit(owner, id, QueueAction("clear", party.revision, Edit.CLEAR, confirm = true))
        assertTrue(party.queue.isEmpty())
        assertEquals(second.itemId, party.current!!.item.id)
        val done = room.finish(owner, id, Finish("finish", true))
        assertNull(room.current().party)
        assertEquals(done, room.finish(owner, id, Finish("finish", true)))
        assertEquals(listOf(Outcome.INTERRUPTED, Outcome.REMOVED, Outcome.INTERRUPTED),
            room.results(owner, id).map { it.outcome })
    }

    @Test fun renameUpdatesOnlyActiveOrdersAndDoesNotInterruptThePlayer() {
        val tv = start()
        add("1")
        add("2")
        add("3", other.identity)
        val before = party
        val updated = room.rename(guest, Guest(" Вика ", "🍒"))
        assertEquals(guest.identity.profile.id, updated.profile.id)
        assertEquals(Role.GUEST, updated.role)
        assertEquals("Вика", updated.profile.name)
        assertEquals(updated.profile, party.current!!.item.author)
        assertEquals(updated.profile, party.queue.first().author)
        assertEquals(other.identity.profile, party.queue.last().author)
        assertEquals(before.current!!.attemptId, party.current!!.attemptId)
        failure("invalid_profile") { room.rename(guest, Guest("  ", "🍒")) }
        room.event(tv, event(party, EventType.Ended))
        val id = party.id
        room.finish(owner, id, Finish("done", true))
        room.rename(guest, Guest("Ника", "🐧"))
        restart()
        assertEquals("Ника", room.authenticate(guest.token).identity.profile.name)
        assertEquals("Вика", room.results(owner, id).first().item.author.name)
        val summary = room.history(owner).single()
        assertEquals(3, summary.count)
        assertEquals(2, summary.authors)
        assertEquals(listOf("🍒", "🦊"), summary.avatars)
    }

    @Test fun durationCanArriveLateSurvivesReconnectionAndStaysScopedToOneItem() {
        val tv = start()
        add("1")
        add("2")
        val old = party
        room.event(tv, event(party, EventType.Started, 0))
        room.event(tv, event(party, EventType.Position, 0).copy(durationMs = 121000))
        room.event(tv, event(party, EventType.Position, 5000))
        room.event(tv, event(party, EventType.PlayerError, 5000))
        assertEquals(Desired.PLAY, party.current!!.desired)
        restart()
        val again = room.connect(tvSession())
        assertEquals(121000L, party.current!!.durationMs)
        assertEquals(5000L, party.current!!.positionMs)
        room.event(again, event(party, EventType.Ended))
        failure("stale_item") { room.event(again, event(old, EventType.Position, 8000).copy(durationMs = 121000)) }
        assertNull(party.current!!.durationMs)
    }

    @Test fun playerFailureIsNotAnItemFailure() {
        val tv = start()
        val first = add("1")
        val second = add("2")
        room.event(tv, event(party, EventType.AutoplayBlocked))
        room.event(tv, event(party, EventType.PlayerError))
        assertEquals(first.itemId, party.current!!.item.id)
        assertEquals(PlayerState.BLOCKED, party.current!!.reported)
        room.event(tv, event(party, EventType.Failed))
        assertEquals(second.itemId, party.current!!.item.id)
    }
}
