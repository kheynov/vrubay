package ru.kheynov.vrubay.core

import java.time.Duration
import java.time.Instant

data class Actor(val id: UserId, val owner: Boolean)
data class DecisionContext(
    val now: Instant,
    val nextAttempt: AttemptId,
    val online: Boolean,
    val displayAvailable: Boolean = false,
)

sealed interface Input {
    data class Enqueue(val order: Order) : Input
    data class Remove(val id: ItemId, val actor: Actor) : Input
    data class EditQueue(val expected: Long, val edit: QueueEdit, val actor: Actor) : Input
    data class Control(val item: ItemId, val attempt: AttemptId, val action: Action) : Input
    data class Report(
        val item: ItemId, val attempt: AttemptId, val signal: Signal,
        val position: Duration? = null, val length: Duration? = null,
    ) : Input
    data object Connected : Input
    data object Disconnected : Input
    data class Recovered(val lastSeen: Instant) : Input
    data class Finish(val actor: Actor) : Input
    data object Expire : Input
}

sealed interface QueueEdit {
    data class Move(val item: ItemId, val index: Int) : QueueEdit
    data class PlayNow(val item: ItemId) : QueueEdit
    data object Clear : QueueEdit
}

sealed interface Action {
    data object Play : Action
    data object Pause : Action
    data object Skip : Action
    data class Seek(val position: Duration) : Action
    data class Display(val fullscreen: Boolean) : Action
}

enum class Signal { Started, Paused, Ended, Failed, AutoplayBlocked, PlayerError, Position }
data class Completed(val order: Order, val result: ResultKind)
data class Transition(
    val state: PartyState,
    val affected: ItemId? = null,
    val closed: CloseReason? = null,
    val completed: List<Completed> = emptyList(),
    val sendToPlayer: Action? = null,
)

fun PartyState.decide(input: Input, context: DecisionContext): Transition {
    val now = context.now
    val change = when (input) {
        is Input.Enqueue -> {
            val next = copy(queue = queue + input.order, idleSince = idleSince?.let { now })
            Transition(next.promote(context), input.order.id)
        }
        is Input.Remove -> {
            val order = waiting(input.id)
            if (!input.actor.owner && order.author.id != input.actor.id) fail(Rule.NOT_AUTHOR)
            Transition(copy(queue = queue - order), order.id, completed = listOf(Completed(order, ResultKind.REMOVED)))
        }
        is Input.EditQueue -> edit(input, context)
        is Input.Control -> control(input, context)
        is Input.Report -> report(input, context)
        Input.Connected -> {
            val resumed = current?.copy(id = context.nextAttempt, observed = Observed.LOADING)
            Transition(if (resumed == null) promote(context) else copy(current = resumed, idleSince = idleSince ?: now))
        }
        Input.Disconnected -> offline(now)
        is Input.Recovered -> offline(input.lastSeen)
        is Input.Finish -> {
            if (!input.actor.owner) fail(Rule.OWNER_REQUIRED)
            close(CloseReason.OWNER)
        }
        Input.Expire -> {
            if (expiresAt()?.let { now >= it } != true) return Transition(this)
            close(CloseReason.IDLE)
        }
    }
    // Telemetry never invalidates a gesture or supersedes an accepted command.
    if (input is Input.Report && input.signal == Signal.Position) return change
    val next = change.state
    val reordered = next.queue !== queue && next.queue.map { it.id } != queue.map { it.id }
    return change.copy(state = next.copy(
        revision = revision + 1,
        queueRevision = if (reordered) queueRevision + 1 else queueRevision,
    ))
}

private fun PartyState.offline(since: Instant) = Transition(copy(
    current = current?.copy(observed = Observed.OFFLINE), idleSince = idleSince ?: since,
))

private fun PartyState.close(reason: CloseReason) = Transition(
    this, closed = reason, completed = buildList {
        current?.let { add(Completed(it.order, ResultKind.INTERRUPTED)) }
        queue.forEach { add(Completed(it, ResultKind.CANCELLED)) }
    },
)
