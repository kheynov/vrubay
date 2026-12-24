package ru.kheynov.vrubay.core

import java.time.Duration

private fun Duration.checked() = takeIf { it in Duration.ZERO..maxPosition } ?: fail(Rule.INVALID_POSITION)

internal fun PartyState.control(command: Input.Control, ctx: DecisionContext): Transition {
    if (!ctx.online) fail(Rule.TV_OFFLINE)
    val playing = matching(command.item, command.attempt)
    val target = when (val action = command.action) {
        Action.Play -> Target.PLAY
        Action.Pause -> Target.PAUSE
        Action.Skip -> return advance(ResultKind.SKIPPED, ctx)
        is Action.Seek -> {
            if (playing.timeline is Timeline.Live) fail(Rule.LIVE_NOT_SEEKABLE)
            action.position.checked()
            playing.target
        }
        is Action.Display -> {
            if (!ctx.displayAvailable) fail(Rule.DISPLAY_UNAVAILABLE)
            return Transition(this, sendToPlayer = action)
        }
    }
    val next = copy(current = playing.copy(target = target), idleSince = idleSince?.let { ctx.now })
    return Transition(next, playing.order.id, sendToPlayer = command.action)
}

internal fun PartyState.report(report: Input.Report, ctx: DecisionContext): Transition {
    val playing = matching(report.item, report.attempt)
    val timeline = when (val old = playing.timeline) {
        Timeline.Live -> Timeline.Live
        is Timeline.OnDemand -> {
            if (report.signal == Signal.Position && report.position == null) fail(Rule.INVALID_POSITION)
            old.copy(
                position = report.position?.checked() ?: old.position,
                length = report.length?.takeIf { it > Duration.ZERO && it <= maxPosition } ?: old.length,
            )
        }
    }
    val updated = playing.copy(timeline = timeline)
    return when (report.signal) {
        Signal.Started -> Transition(copy(
            current = updated.copy(observed = Observed.PLAYING, target = Target.PLAY),
            idleSince = null,
        ))
        Signal.Paused -> Transition(copy(
            current = updated.copy(observed = Observed.PAUSED, target = Target.PAUSE),
            idleSince = idleSince ?: ctx.now,
        ))
        Signal.Ended -> advance(ResultKind.ENDED, ctx)
        Signal.Failed -> advance(ResultKind.FAILED, ctx)
        Signal.AutoplayBlocked, Signal.PlayerError -> Transition(copy(
            current = updated.copy(
                observed = Observed.BLOCKED,
                target = if (report.signal == Signal.AutoplayBlocked) Target.PAUSE else updated.target,
            ),
            idleSince = idleSince ?: ctx.now,
        ))
        Signal.Position -> Transition(copy(current = updated))
    }
}
