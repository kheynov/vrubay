package ru.kheynov.vrubay.domain

import ru.kheynov.vrubay.protocol.*

internal data class PlayerView(
    val state: String = "idle",
    val position: Long = 0,
    val duration: Long = 0,
    val note: String = "",
) {
    val playing get() = state == "playing" || state == "buffering" || state == "loading"
    val needsControls get() = state == "blocked" || state == "held"

    fun seekTarget(ms: Long) = ms.coerceIn(0, duration.takeIf { it > 0 } ?: MAX_POSITION_MS)

    fun shouldReport(previous: PlayerView, elapsedMs: Long): Boolean =
        (state == "playing" || state == "paused") &&
            (previous.duration != duration ||
                (previous.position != position && (state == "paused" || elapsedMs >= 1000)))
}

internal const val SEEK_STEP_MS = 10_000L

internal data class PlayerEvent(val type: EventType, val position: Long)
internal data class PlayerSnapshot(
    val attemptId: String,
    val view: PlayerView,
    val events: List<PlayerEvent>,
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
