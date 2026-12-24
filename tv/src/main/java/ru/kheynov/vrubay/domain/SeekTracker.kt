package ru.kheynov.vrubay.domain

import ru.kheynov.vrubay.protocol.*

/** Only the adapter knows that an iframe may round seekTo or advance before the next poll. */
internal class SeekTracker {
    private data class Pending(val id: String, val target: Long, val expires: Long)
    private var pending: Pending? = null

    fun begin(command: Transport, now: Long) {
        pending = Pending(command.commandId, checkNotNull(command.positionMs), now + 6000)
    }

    fun clear() { pending = null }

    fun expire(now: Long): String? {
        val seek = pending ?: return null
        if (now < seek.expires) return null
        clear()
        return seek.id
    }

    fun observe(snapshot: PlayerSnapshot, now: Long): Pair<String, EventType>? {
        val seek = pending ?: return null
        expire(now)?.let { return it to EventType.SeekFailed }
        val view = snapshot.view
        val reached = snapshot.seekId == seek.id && view.state in setOf(PlayerPhase.PLAYING, PlayerPhase.PAUSED) &&
            view.position - seek.target in -250L..2000L
        if (!reached && !view.needsControls) return null
        clear()
        return seek.id to if (reached) EventType.SeekApplied else EventType.SeekFailed
    }
}
