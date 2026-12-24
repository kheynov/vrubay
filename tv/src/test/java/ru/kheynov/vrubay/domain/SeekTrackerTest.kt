package ru.kheynov.vrubay.domain

import ru.kheynov.vrubay.protocol.*
import kotlin.test.*

class SeekTrackerTest {
    @Test fun onlyLatestMatchingPlayerObservationConfirmsASeek() {
        val tracker = SeekTracker()
        val command = Transport("a", "item", "attempt", Control.SEEK, 5000)
        val view = PlayerView(PlayerPhase.PLAYING, 5140)
        val old = PlayerSnapshot("attempt", view, emptyList(), "a")
        tracker.begin(command, 100)
        tracker.begin(command.copy(commandId = "b"), 200)
        assertNull(tracker.observe(old, 500))
        val current = old.copy(seekId = "b")
        assertNull(tracker.observe(current.copy(view = view.copy(position = 1000)), 600))
        assertEquals("b" to EventType.SeekApplied, tracker.observe(current, 700))
        assertNull(tracker.observe(current, 800))
        tracker.begin(command, 1000)
        assertEquals("a" to EventType.SeekFailed, tracker.observe(current, 7000))
        tracker.begin(command, 8000)
        tracker.clear()
        assertNull(tracker.observe(old, 8100))
    }
}
