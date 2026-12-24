package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.core.*
import java.time.Duration

internal fun Profile.author() = Author(UserId(id), name, emoji)
internal fun Identity.actor() = Actor(UserId(profile.id), role == Role.OWNER)
internal fun Order.dto() = Item(id.value, media.externalId, Profile(author.id.value, author.name, author.emoji),
    createdAt.toEpochMilli(), title, media.live)
internal fun Attempt.dto(): Playback {
    val progress = timeline as? Timeline.OnDemand
    return Playback(order.dto(), id.value, PlayerState.valueOf(observed.name), Desired.valueOf(target.name),
        progress?.position?.toMillis() ?: 0L, progress?.length?.toMillis())
}
internal fun PartyState.dto() = Party(id.value, startedAt.toEpochMilli(), idleSince?.toEpochMilli(),
    revision, current?.dto(), queue.map { it.dto() }, queueRevision)

internal fun Transport.input(): Input.Control {
    val operation = when (action) {
        Control.PLAY -> Action.Play
        Control.PAUSE -> Action.Pause
        Control.SEEK -> Action.Seek(Duration.ofMillis(positionMs ?: reject("invalid_position")))
        Control.SKIP -> Action.Skip
        Control.FULLSCREEN -> Action.Display(true)
        Control.SHOW_QUEUE -> Action.Display(false)
        Control.CAPTIONS_ON -> Action.Captions(true)
        Control.CAPTIONS_OFF -> Action.Captions(false)
    }
    return Input.Control(ItemId(itemId), AttemptId(attemptId), operation)
}

internal fun QueueAction.input(user: Identity): Input.EditQueue {
    if (user.role != Role.GUEST || action != Edit.NOW) owner(user)
    if ((action == Edit.CLEAR || action == Edit.NOW) && !confirm) reject("confirmation_required")
    fun item() = ItemId(itemId ?: reject("not_waiting", 409))
    val edit = when (action) {
        Edit.NOW -> QueueEdit.PlayNow(item())
        Edit.CLEAR -> QueueEdit.Clear
        Edit.NEXT -> QueueEdit.Move(item(), 0)
        Edit.MOVE -> QueueEdit.Move(item(), index ?: reject("index_required"))
    }
    return Input.EditQueue(queueRevision, edit, user.actor())
}

internal fun TvEvent.input() = Input.Report(ItemId(itemId), AttemptId(attemptId),
    Signal.valueOf(type.name), positionMs?.let(Duration::ofMillis), durationMs?.let(Duration::ofMillis))

internal inline fun <T> translateRules(action: () -> T): T = try {
    action()
} catch (failure: RuleViolation) {
    val code = when (failure.rule) {
        Rule.NOT_AUTHOR, Rule.OWNER_REQUIRED -> 403
        Rule.INVALID_INDEX, Rule.INVALID_POSITION -> 400
        else -> 409
    }
    reject(failure.rule.name.lowercase(), code)
}
