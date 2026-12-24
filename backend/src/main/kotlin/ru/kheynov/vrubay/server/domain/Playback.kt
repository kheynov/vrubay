package ru.kheynov.vrubay.server.domain

import ru.kheynov.vrubay.protocol.*

internal fun controlPlayback(
    party: Party, request: Transport, online: Boolean, displayAvailable: Boolean, now: Long,
): Change {
    if (!online) reject("tv_offline", 409)
    val current = matching(party, request.itemId, request.attemptId)
    val desired = when (request.action) {
        Control.PLAY -> Desired.PLAY
        Control.PAUSE -> Desired.PAUSE
        Control.SEEK -> {
            checkPosition(request.positionMs)
            current.desired
        }
        Control.FULLSCREEN, Control.SHOW_QUEUE -> {
            if (!displayAvailable) reject("display_unavailable", 409)
            // The TV confirms the mode; don't alter playback or reset the idle timer.
            return Change(party, transport = request)
        }
        Control.SKIP -> return advance(party, Outcome.SKIPPED, now)
    }
    // Only a TV report updates observed playback or position.
    val next = party.copy(current = current.copy(desired = desired), idleSince = party.idleSince?.let { now })
    return Change(next, current.item.id, transport = request)
}

internal fun matching(party: Party, itemId: String, attemptId: String): Playback =
    party.current?.takeIf { it.item.id == itemId && it.attemptId == attemptId } ?: reject("stale_item", 409)

internal fun checkPosition(value: Long?): Long =
    value?.takeIf { it in 0..MAX_POSITION_MS } ?: reject("invalid_position")

internal fun playbackEvent(party: Party, updated: Playback, type: EventType, now: Long): Change =
    when (type) {
        EventType.Started -> Change(party.copy(
            current = updated.copy(reported = PlayerState.PLAYING, desired = Desired.PLAY),
            idleSince = null,
        ))
        EventType.Paused -> Change(party.copy(
            current = updated.copy(reported = PlayerState.PAUSED, desired = Desired.PAUSE),
            idleSince = party.idleSince ?: now,
        ))
        EventType.Ended -> advance(party, Outcome.ENDED, now)
        EventType.Failed -> advance(party, Outcome.FAILED, now)
        EventType.AutoplayBlocked, EventType.PlayerError -> Change(party.copy(
            current = updated.copy(
                reported = PlayerState.BLOCKED,
                desired = if (type == EventType.AutoplayBlocked) Desired.PAUSE else updated.desired,
            ),
            idleSince = party.idleSince ?: now,
        ))
        EventType.Position, EventType.Fullscreen, EventType.Windowed -> error("already handled")
    }
