package ru.kheynov.vrubay.server

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.data.Database
import ru.kheynov.vrubay.server.application.*
import kotlinx.coroutines.launch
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
private val IDLE_MS = ru.kheynov.vrubay.core.idleTimeout.toMillis()
internal fun PartyEngine.testTv(): Session {
    registerTv("test-device")
    return authenticateTv("test-device")
}
internal fun event(party: Party, type: EventType, ms: Long? = null): TvEvent {
    val p = checkNotNull(party.current)
    return TvEvent(type, party.id, p.item.id, p.attemptId, ms)
}

class RoomTest {
    private val dir = Files.createTempDirectory("vrubay-room-")
    private val path = dir.resolve("test.sqlite")
    private var db = Database(path)
    private val clock = TestClock()
    private var room = PartyEngine(db, clock)
    private val guest = room.sessions.guest(Guest("Дима", "🦊"), null)
    private val other = room.sessions.guest(Guest("Дима", "🦊"), null)
    private val owner = room.sessions.pair(db.issuePairing(clock.now), null).identity
    private val party get() = checkNotNull(room.current().party)

    @Test fun credentialsAreNotIncludedInLogRepresentations() {
        assertFalse(guest.token in guest.toString())
        val link = Pairing(db.issuePairing(clock.now))
        assertFalse(link.token in link.toString())
        assertEquals(link, wire.decodeFromString<Pairing>(wire.encodeToString(link)))
    }

    @AfterTest fun close() {
        db.close()
        dir.toFile().deleteRecursively()
    }

    private fun restart() {
        db.close()
        db = Database(path)
        room = PartyEngine(db, clock)
    }

    private fun failure(code: String, action: () -> Unit) {
        assertEquals(code, assertFailsWith<ProblemException> { action() }.error)
    }

    private fun add(key: String, user: Identity = guest.identity) =
        room.enqueue(user, party.id, Request(key, VIDEO))

    private fun start(): Peer {
        return room.connect(room.testTv())
    }

    @Test fun failedReceiptRollsBackQueueAndDoesNotTriggerEffects() = kotlinx.coroutines.runBlocking {
        val broken = object : Storage by db {
            override fun remember(actorId: String, key: ru.kheynov.vrubay.core.CommandId,
                signature: String, response: Ack) = error("simulated failure")
        }
        room = PartyEngine(broken, clock)
        val tv = start()
        val previous = party
        while (tv.outgoing.tryReceive().isSuccess) { /* drain initial state */ }
        assertFailsWith<IllegalStateException> { add("broken") }
        assertEquals(previous, party)
        assertEquals(previous, db.load()!!.party.dto())
        assertTrue(tv.outgoing.tryReceive().isFailure)
        var signalled = false
        val collector = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            room.metadata.consume({ signalled = true; room.activeState() }) { fail("unexpected metadata") }
        }
        collector.cancel()
        assertFalse(signalled)
        restart()
        assertTrue(party.queue.isEmpty())
        assertNull(party.current)
    }

    @Test fun metadataQueueConflatesWakeupsNotOrdersAndRecoversAfterRestart() = kotlinx.coroutines.runBlocking {
        repeat(70) { i -> room.enqueue(guest.identity, party.id, Request("title-$i", "https://youtu.be/" + i.toString().padStart(11, '0'))) }
        restart()
        val seen = mutableSetOf<String>()
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        val worker = launch {
            room.metadata.consume(room::activeState) {
                seen.add(it)
                if (seen.size == 70) done.complete(Unit)
            }
        }
        try {
            kotlinx.coroutines.withTimeout(3000) { done.await() }
            assertEquals(party.queue.map { it.videoId }.toSet(), seen)
        } finally { worker.cancel() }
    }

    @Test fun liveSurvivesRestartWithoutAnOffsetAndEndsExactlyOnce() {
        val tv = start()
        val link = "https://www.youtube.com/live/kXYiU_JCYtU?si=share"
        for (invalid in listOf("https://youtube.com/@channel/live", "https://youtube.com/live/short",
            "https://www.youtube.com.live.example/live/kXYiU_JCYtU", "https://rutube.ru/live/kXYiU_JCYtU")) {
            failure("invalid_link") { room.enqueue(guest.identity, party.id, Request("bad", invalid)) }
        }
        room.enqueue(guest.identity, party.id, Request("live", link))
        val current = party.current!!
        assertTrue(current.item.isLive)
        assertEquals("kXYiU_JCYtU", current.item.videoId)
        val next = add("next")
        assertFalse(party.queue.single().isLive)
        val elapsed = MAX_POSITION_MS + 50_000
        room.event(tv, event(party, EventType.Started, elapsed).copy(durationMs = 20000))
        room.event(tv, event(party, EventType.Position, elapsed))
        assertEquals(0L, party.current!!.positionMs)
        assertNull(party.current!!.durationMs)
        failure("live_not_seekable") {
            room.playback(guest.identity, party.id, Transport("seek", current.item.id, current.attemptId, Control.SEEK, 0))
        }
        room.event(tv, event(party, EventType.Paused))
        restart()
        val resumed = room.connect(room.testTv())
        assertTrue(party.current!!.item.isLive)
        assertEquals(Desired.PAUSE, party.current!!.desired)
        room.event(resumed, event(party, EventType.Started))
        val ended = event(party, EventType.Ended, elapsed)
        room.event(resumed, ended)
        failure("stale_item") { room.event(resumed, ended) }
        assertEquals(next.itemId, party.current!!.item.id)
        assertFalse(party.current!!.item.isLive)
        assertTrue(room.played(party.id).single().item.isLive)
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
                if (cmd == second) {
                    val superseded = assertIs<ServerMessage.SeekResult>(phone.next())
                    assertEquals(SeekStatus.SUPERSEDED, superseded.status)
                    assertEquals(first.commandId, superseded.commandId)
                }
                assertEquals(ServerMessage.SeekRequested(
                    party.id, cmd.itemId, cmd.attemptId, cmd.commandId, cmd.positionMs!!, ack.revision,
                ), phone.next())
                assertEquals(state, phone.next())
            }
        }
        (phones + tv).forEach { assertTrue(it.outgoing.tryReceive().isFailure) }
        room.event(tv, event(party, EventType.Position, 90200))
        room.event(tv, event(party, EventType.SeekApplied, 30300).copy(commandId = first.commandId))
        assertEquals(1000L, party.current!!.positionMs)
        phones.forEach { assertTrue(it.outgoing.tryReceive().isFailure) }
        room.event(tv, event(party, EventType.SeekApplied, 90200).copy(commandId = second.commandId))
        assertEquals(90200L, party.current!!.positionMs)
        phones.forEach {
            val applied = assertIs<ServerMessage.SeekResult>(it.next())
            assertEquals(SeekStatus.APPLIED, applied.status)
            assertEquals(second.commandId, applied.commandId)
            assertEquals(90200L, applied.positionMs)
            assertIs<ServerMessage.State>(it.next())
        }
        room.playback(guest.identity, party.id, first.copy(commandId = "timeout"))
        room.event(tv, event(party, EventType.SeekFailed).copy(commandId = "timeout"))
        phones.forEach {
            assertIs<ServerMessage.SeekRequested>(it.next())
            assertIs<ServerMessage.State>(it.next())
            assertEquals(SeekStatus.FAILED, assertIs<ServerMessage.SeekResult>(it.next()).status)
        }
        assertEquals(90200L, party.current!!.positionMs)
    }

    @Test fun captionsFollowTheActiveTvAttemptNotTheLastButtonPress() {
        val tv = start()
        add("first")
        add("next")
        val initial = party
        val current = initial.current!!
        val off = Transport("off", current.item.id, current.attemptId, Control.CAPTIONS_OFF)
        assertFalse(wire.encodeToString(room.current()).contains("captions"))
        failure("captions_unavailable") { room.playback(guest.identity, party.id, off) }
        room.event(tv, event(initial, EventType.CaptionsOn))
        room.playback(guest.identity, party.id, off)
        assertEquals(CaptionState.ON, room.current().captions)
        room.event(tv, event(initial, EventType.CaptionsOff))
        assertEquals(CaptionState.OFF, room.current().captions)
        assertEquals(current, party.current)
        room.event(tv, event(initial, EventType.Ended))
        assertNull(room.current().captions)
        failure("stale_item") { room.event(tv, event(initial, EventType.CaptionsOn)) }
        room.event(tv, event(party, EventType.CaptionsUnavailable))
        assertEquals(CaptionState.UNAVAILABLE, room.current().captions)
        room.disconnect(tv)
        assertNull(room.current().captions)
    }

    @Test fun displayModeRequiresLiveTvAndAcknowledgementForTheCurrentAttempt() {
        val tv = start()
        add("first")
        val initial = party
        val current = initial.current!!
        val show = Transport("cinema", current.item.id, current.attemptId, Control.FULLSCREEN)
        assertNull(room.current().fullscreen)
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
        val again = room.connect(room.testTv())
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
        val id = party.id
        assertFalse(room.current().tvOnline)
        val a = add("1")
        assertEquals(a, add("1"))
        val b = add("1", other.identity)
        assertNotEquals(a.itemId, b.itemId)
        assertEquals(listOf(a.itemId, b.itemId), party.queue.map { it.id })
        failure("command_id_reused") { room.enqueue(guest.identity, id, Request("1", "https://youtu.be/eVTXPUF4Oz4")) }
        failure("not_author") { room.remove(other.identity, id, a.itemId!!, "2") }
        room.remove(guest.identity, id, a.itemId!!, "2")
        assertEquals(b.itemId, party.queue.single().id)
        failure("owner_required") { room.archive(other.identity) }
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
        assertEquals(guest, room.sessions.authenticate(guest.token))
        assertEquals(playing.id, party.id)
        assertEquals(since, party.idleSince)
        assertEquals(a, add("a"))
        assertEquals(a.itemId, party.current!!.item.id)
        assertEquals(17536L, party.current!!.positionMs)
        assertEquals(listOf(b.itemId, c.itemId), party.queue.map { it.id })
        assertEquals(other.identity.profile, party.queue.first().author)
        val tv2 = room.connect(room.testTv())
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
        val newTv = room.connect(room.testTv())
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
        val newer = room.connect(room.testTv())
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
        assertEquals(old.id, party.id)
        assertEquals(old.current!!.item, party.current!!.item)
        assertEquals(1, party.queue.size)
        assertTrue(room.archive(owner).isEmpty())
        assertTrue(room.results(owner, old.id).isEmpty())
    }

    @Test fun clearsOnlyHistoryOnceAfter24IdleHoursAndKeepsPlaybackAndReceipts() {
        val tv = start()
        add("played")
        add("paused")
        val waiting = add("waiting")
        room.event(tv, event(party, EventType.Ended))
        room.event(tv, event(party, EventType.Started))
        clock.now += 2 * IDLE_MS
        room.tick()
        assertEquals(1, room.played(party.id).size)
        room.event(tv, event(party, EventType.Paused, 17400))
        val before = party
        clock.now += 86_400_000 - 1
        room.tick()
        assertEquals(1, room.played(party.id).size)
        while (tv.outgoing.tryReceive().isSuccess) { /* drain */ }
        clock.now++
        room.tick()
        assertTrue(room.played(party.id).isEmpty())
        assertEquals(before.current, party.current)
        assertEquals(before.queue, party.queue)
        assertEquals(before.queueRevision, party.queueRevision)
        assertEquals(waiting, add("waiting"))
        assertIs<ServerMessage.State>(tv.outgoing.tryReceive().getOrThrow())
        assertTrue(tv.outgoing.tryReceive().isFailure)
        val cleared = party
        room.tick()
        assertEquals(cleared, party)
        restart()
        assertEquals(cleared.startedAt, party.startedAt)
        assertEquals(17400, party.current!!.positionMs)
        assertEquals(Desired.PAUSE, party.current!!.desired)
        assertEquals(before.queue, party.queue)
        assertTrue(room.played(party.id).isEmpty())
        val again = start()
        room.event(again, event(party, EventType.Ended))
        assertEquals(1, room.played(party.id).size)
        clock.now += IDLE_MS
        restart()
        assertTrue(room.played(party.id).isEmpty())
    }

    @Test fun idleCleanupAlsoPurgesPreviousVersionsArchive() {
        java.sql.DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { sql ->
                sql.executeUpdate("INSERT INTO parties(id,started_at,last_seen,ended_at,reason) VALUES('old',1,2,2,'OWNER')")
                sql.executeUpdate("INSERT INTO receipts VALUES('old','actor','key','fingerprint',1,NULL)")
            }
        }
        assertEquals("old", room.archive(owner).single().id)
        clock.now += IDLE_MS
        assertTrue(room.archive(owner).isEmpty())
        restart()
        assertTrue(room.archive(owner).isEmpty())
    }

    @Test fun tvCanCorrectBothLinkHintsWithoutRestartingOrAcceptingStaleEvents() {
        val tv = start()
        add("one")
        val initial = party
        room.event(tv, event(initial, EventType.Started, 1500).copy(durationMs = 5000))
        room.event(tv, event(initial, EventType.Live))
        val live = party.current!!
        assertTrue(live.item.isLive)
        assertNull(live.durationMs)
        assertEquals(0, live.positionMs)
        assertEquals(initial.current!!.attemptId, live.attemptId)
        failure("live_not_seekable") {
            room.playback(guest.identity, party.id, Transport("no", live.item.id, live.attemptId, Control.SEEK, 500))
        }
        room.enqueue(guest.identity, party.id, Request("two", "https://youtube.com/live/abcdefghijk"))
        room.event(tv, event(initial, EventType.Ended))
        failure("stale_item") { room.event(tv, event(initial, EventType.OnDemand)) }
        assertTrue(party.current!!.item.isLive)
        room.event(tv, event(party, EventType.OnDemand, 1200).copy(durationMs = 12500))
        assertFalse(party.current!!.item.isLive)
        assertEquals(12500, party.current!!.durationMs)
        restart()
        assertEquals(1200, party.current!!.positionMs)
        assertFalse(party.current!!.item.isLive)
        assertTrue(room.played(party.id).single().item.isLive)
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
        room.connect(room.testTv())
        assertEquals(pausedAt, party.idleSince)
        clock.now += IDLE_MS / 2
        restart()
        assertEquals(Desired.PAUSE, party.current!!.desired)
        assertEquals(clock.now, party.startedAt)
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
        assertEquals(clock.now, party.startedAt)
        assertNotNull(party.current)
    }

    @Test fun pairIsSingleUseTimeLimitedAndRotatesCredentials() {
        val expired = db.issuePairing(clock.now)
        clock.now += PAIRING_MS
        failure("pairing_invalid") { room.sessions.pair(expired, null) }
        val code = db.issuePairing(clock.now)
        val admin = room.sessions.pair(code, guest.token)
        assertEquals(guest.identity.profile, admin.identity.profile)
        assertEquals(Role.OWNER, admin.identity.role)
        assertNotEquals(guest.token, admin.token)
        failure("unauthorized") { room.sessions.authenticate(guest.token) }
        failure("pairing_invalid") { room.sessions.pair(code, null) }
        restart()
        assertEquals(admin, room.sessions.authenticate(admin.token))
        room.sessions.logout(admin.identity)
        failure("unauthorized") { room.sessions.authenticate(admin.token) }
    }

    @Test fun guestCanPlayAnyoneNextImmediatelyWithoutReorderingTheRest() {
        val tv = start()
        val previous = add("current")
        val first = add("first")
        val chosen = add("chosen", other.identity)
        val last = add("last")
        val id = party.id
        val old = party
        val request = QueueAction("now", party.queueRevision, Edit.NOW, chosen.itemId, confirm = true)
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
        val request = QueueAction("now", party.queueRevision, Edit.NOW, item.itemId, confirm = true)
        for (action in listOf(Edit.MOVE, Edit.NEXT, Edit.CLEAR)) {
            failure("owner_required") { room.edit(guest.identity, id, request.copy(action = action)) }
        }
        failure("owner_required") { room.edit(television, id, request) }
        room.disconnect(tv)
        val offline = party
        failure("tv_offline") { room.edit(guest.identity, id, request.copy(queueRevision = offline.queueRevision)) }
        assertEquals(offline, party)
        assertTrue(room.played(id).isEmpty())
    }

    @Test fun ownerCanReorderInterruptAndClearWaitingOrdersOnly() {
        start()
        val first = add("1")
        val second = add("2")
        val third = add("3")
        val id = party.id
        val next = QueueAction("next", party.queueRevision, Edit.NEXT, third.itemId)
        failure("owner_required") { room.edit(guest.identity, id, next) }
        room.edit(owner, id, next)
        assertEquals(third.itemId, party.queue.first().id)
        failure("stale_revision") { room.edit(owner, id, next.copy(commandId = "stale")) }
        room.edit(owner, id, QueueAction("move", party.queueRevision, Edit.MOVE, third.itemId, index = 1))
        assertEquals(first.itemId, party.current!!.item.id)
        assertEquals(second.itemId, party.queue.first().id)
        room.edit(owner, id, QueueAction("now", party.queueRevision, Edit.NOW, second.itemId, confirm = true))
        assertEquals(second.itemId, party.current!!.item.id)
        room.edit(owner, id, QueueAction("clear", party.queueRevision, Edit.CLEAR, confirm = true))
        assertTrue(party.queue.isEmpty())
        assertEquals(second.itemId, party.current!!.item.id)
        assertEquals(listOf(Outcome.INTERRUPTED, Outcome.REMOVED),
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
        room.rename(guest, Guest("Ника", "🐧"))
        restart()
        assertEquals("Ника", room.sessions.authenticate(guest.token).identity.profile.name)
        assertEquals("Вика", room.results(owner, id).first().item.author.name)
        assertTrue(room.archive(owner).isEmpty())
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
        val again = room.connect(room.testTv())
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
