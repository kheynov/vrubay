package ru.kheynov.vrubay.domain

import ru.kheynov.vrubay.protocol.*
import kotlin.test.*

class PlaybackTest {
    @Test fun seekStaysInsideKnownAndUnknownDurations() {
        assertEquals(0L, PlayerView().seekTarget(-10))
        assertEquals(MAX_POSITION_MS, PlayerView().seekTarget(Long.MAX_VALUE))
        assertEquals(5000L, PlayerView(duration = 5000).seekTarget(6000))
    }

    @Test fun playbackTicksAreThrottledButDurationAndPausedSeeksAreImmediate() {
        val old = PlayerView(PlayerPhase.PLAYING, position = 1000)
        val tick = old.copy(position = 1400)
        assertFalse(tick.shouldReport(old, 400))
        assertTrue(tick.shouldReport(old, 1000))
        assertTrue(tick.copy(state = PlayerPhase.PAUSED).shouldReport(old, 0))
        assertTrue(old.copy(duration = 30000).shouldReport(old, 0))
        assertFalse(old.shouldReport(old, 2000))
    }

    @Test fun commandsMustMatchTheCurrentPlaybackAttempt() {
        val item = Item("clip", "video", Profile("id", "Guest", "G"), 0)
        val load = ServerMessage.Load("party", Playback(item, "new"))
        val cmd = Transport("cmd", item.id, "new", Control.PAUSE)
        assertTrue(load.matches(ServerMessage.Command("party", cmd)))
        assertFalse(load.matches(ServerMessage.Command("other", cmd)))
        assertFalse(load.matches(ServerMessage.Command("party", cmd.copy(attemptId = "old"))))
    }
}
