package ru.kheynov.vrubay.domain

import ru.kheynov.vrubay.protocol.*

internal enum class PlayerPhase { IDLE, LOADING, PLAYING, PAUSED, BUFFERING, BLOCKED, HELD, FINISHED }

internal data class PlayerView(
    val state: PlayerPhase = PlayerPhase.IDLE,
    val position: Long = 0,
    val duration: Long = 0,
    val note: String = "",
) {
    val playing get() = state == PlayerPhase.PLAYING || state == PlayerPhase.BUFFERING || state == PlayerPhase.LOADING
    val needsControls get() = state == PlayerPhase.BLOCKED || state == PlayerPhase.HELD

    fun seekTarget(ms: Long) = ms.coerceIn(0, duration.takeIf { it > 0 } ?: MAX_POSITION_MS)

    fun shouldReport(previous: PlayerView, elapsedMs: Long): Boolean =
        (state == PlayerPhase.PLAYING || state == PlayerPhase.PAUSED) &&
            (previous.duration != duration ||
                (previous.position != position && (state == PlayerPhase.PAUSED || elapsedMs >= 1000)))
}

internal const val SEEK_STEP_MS = 10_000L

internal data class PlayerEvent(val type: EventType, val position: Long)
internal data class PlayerSnapshot(
    val attemptId: String,
    val view: PlayerView,
    val events: List<PlayerEvent>,
    val seekId: String? = null,
    val online: Boolean = true,
)

internal fun ServerMessage.Load.matches(command: ServerMessage.Command) =
    partyId == command.partyId && playback.attemptId == command.command.attemptId &&
        playback.item.id == command.command.itemId

internal fun Party.newestAddition(previous: Party?): Item? {
    if (previous == null || previous.id != id) return null
    val known = previous.queue.mapTo(mutableSetOf()) { it.id }
    previous.current?.let { known.add(it.item.id) }
    return queue.lastOrNull { it.id !in known }
}
