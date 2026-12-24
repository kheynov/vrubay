package ru.kheynov.vrubay.core

import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import kotlin.test.*

class DecisionTest {
    private val now = Instant.ofEpochSecond(100)
    private val guest = Actor(UserId("g"), false)
    private val owner = Actor(UserId("o"), true)
    private val author = Author(guest.id, "Guest", "G")
    private val a = Order(ItemId("a"), Media("video", false), author, now)
    private val b = a.copy(id = ItemId("b"))
    private val c = a.copy(id = ItemId("c"))
    private val playing = Attempt(a, AttemptId("old"))
    private val party = PartyState(PartyId("party"), now, current = playing, queue = listOf(b, c))
    private val ctx = DecisionContext(now.plusSeconds(5), AttemptId("next"), true)

    @Test fun playNowInterruptsOnlyCurrent() {
        val cmd = Input.EditQueue(1, QueueEdit.PlayNow(c.id), guest)
        val change = party.decide(cmd, ctx)
        assertEquals(c, change.state.current?.order)
        assertEquals(listOf(b), change.state.queue)
        assertEquals(listOf(Completed(a, ResultKind.INTERRUPTED)), change.completed)
        assertEquals(listOf(b, c), party.queue)
        assertEquals(change, party.decide(cmd, ctx))
    }

    @Test fun unrelatedPlaybackDoesNotCancelReorderButAQueueChangeDoes() {
        val move = Input.EditQueue(party.queueRevision, QueueEdit.Move(c.id, 0), owner)
        val paused = party.decide(Input.Control(a.id, playing.id, Action.Pause), ctx).state
            .decide(Input.Report(a.id, playing.id, Signal.Paused), ctx).state
        assertEquals(3L, paused.revision)
        val moved = paused.decide(move, ctx).state
        assertEquals(listOf(c, b), moved.queue)
        assertEquals(Rule.STALE_REVISION, assertFailsWith<RuleViolation> { moved.decide(move, ctx) }.rule)
    }

    @Test fun expirationIsInclusiveButNeverClosesAnActivePlayer() {
        val late = ctx.copy(now = now.plus(idleTimeout))
        assertNull(party.decide(Input.Expire, ctx).closed)
        assertNull(party.copy(idleSince = null).decide(Input.Expire, late).closed)
        val result = party.decide(Input.Expire, late)
        assertEquals(CloseReason.IDLE, result.closed)
        assertEquals(listOf(ResultKind.INTERRUPTED, ResultKind.CANCELLED, ResultKind.CANCELLED),
            result.completed.map { it.result })
    }

    @Test fun liveHasNoSeekOrProgress() {
        val live = party.copy(current = Attempt(a.copy(media = Media("live", true)), playing.id))
        val progress = Input.Report(a.id, playing.id, Signal.Position, Duration.ofDays(3))
        assertEquals(live, live.decide(progress, ctx).state)
        val seek = Input.Control(a.id, playing.id, Action.Seek(Duration.ZERO))
        assertEquals(Rule.LIVE_NOT_SEEKABLE, assertFailsWith<RuleViolation> { live.decide(seek, ctx) }.rule)
    }

    @Test fun everyAcceptedOrderIsExactlyOnceInWaitingPlayingOrHistory() {
        val random = Random(42)
        var state = party
        val accepted = mutableSetOf(a.id, b.id, c.id)
        val history = mutableSetOf<ItemId>()
        repeat(1500) { step ->
            val current = state.current
            val order = state.queue.randomOrNull(random)
            val input = when (random.nextInt(7)) {
                0 -> current?.let { Input.Report(it.order.id, it.id, Signal.Ended) }
                1 -> order?.let { Input.Remove(it.id, guest) }
                2 -> current?.let { Input.Control(it.order.id, it.id, Action.Skip) }
                3 -> order?.let { Input.EditQueue(state.queueRevision, QueueEdit.Move(it.id, 0), owner) }
                4 -> order?.let { Input.EditQueue(state.queueRevision, QueueEdit.PlayNow(it.id), guest) }
                else -> null
            } ?: Input.Enqueue(a.copy(id = ItemId(step.toString()).also { accepted.add(it) }))
            val transition = state.decide(input, ctx.copy(nextAttempt = AttemptId("try-" + step)))
            state = transition.state
            transition.completed.forEach { assertTrue(history.add(it.order.id)) }
            val orders = state.queue.map { it.id } + listOfNotNull(state.current?.order?.id) + history
            assertEquals(accepted.size, orders.size)
            assertEquals(accepted, orders.toSet())
        }
    }
}
