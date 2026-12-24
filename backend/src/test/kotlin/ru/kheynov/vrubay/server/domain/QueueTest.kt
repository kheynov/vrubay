package ru.kheynov.vrubay.server.domain

import ru.kheynov.vrubay.protocol.*
import kotlin.test.*

class QueueTest {
    private val author = Profile("id", "Guest", "G")
    private val current = Item("old", "video", author, 0)
    private val next = current.copy(id = "next")
    private val later = current.copy(id = "later")
    private val party = Party("party", 0, current = Playback(current, "attempt"), queue = listOf(next, later))

    @Test fun playNowInterruptsOnlyTheCurrentItemAndPreservesTheQueue() {
        val command = QueueAction("cmd", party.revision, Edit.NOW, itemId = later.id, confirm = true)
        val change = editQueue(party, command, online = true, now = 10)
        assertEquals(later, change.party.current?.item)
        assertEquals(listOf(next), change.party.queue)
        assertEquals(listOf(ItemOutcome(current, Outcome.INTERRUPTED)), change.results)
        assertEquals(listOf(next, later), party.queue)
    }

    @Test fun finishSeparatesInterruptedPlaybackFromCancelledRequests() {
        val change = end(party, "IDLE")
        assertEquals(listOf(
            ItemOutcome(current, Outcome.INTERRUPTED),
            ItemOutcome(next, Outcome.CANCELLED),
            ItemOutcome(later, Outcome.CANCELLED),
        ), change.results)
    }
}
