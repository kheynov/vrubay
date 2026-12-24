package ru.kheynov.vrubay.core

internal fun PartyState.waiting(id: ItemId): Order = queue.find { it.id == id } ?: fail(Rule.NOT_WAITING)

internal fun PartyState.promote(ctx: DecisionContext): PartyState {
    if (!ctx.online || current != null || queue.isEmpty()) return this
    return copy(current = Attempt(queue.first(), ctx.nextAttempt), queue = queue.drop(1))
}

internal fun PartyState.advance(result: ResultKind, ctx: DecisionContext): Transition {
    val order = current?.order ?: fail(Rule.STALE_ITEM)
    val next = copy(current = null, idleSince = ctx.now).promote(ctx)
    return Transition(next, order.id, completed = listOf(Completed(order, result)))
}

internal fun PartyState.edit(command: Input.EditQueue, ctx: DecisionContext): Transition {
    val edit = command.edit
    if (!command.actor.owner && edit !is QueueEdit.PlayNow) fail(Rule.OWNER_REQUIRED)
    if (command.expected != queueRevision) fail(Rule.STALE_REVISION)
    return when (edit) {
        QueueEdit.Clear -> Transition(copy(queue = emptyList()), completed = queue.map { Completed(it, ResultKind.REMOVED) })
        is QueueEdit.Move -> {
            val order = waiting(edit.item)
            if (edit.index !in queue.indices) fail(Rule.INVALID_INDEX)
            val moved = queue.toMutableList().apply { remove(order); add(edit.index, order) }
            Transition(copy(queue = moved), order.id)
        }
        is QueueEdit.PlayNow -> {
            val order = waiting(edit.item)
            if (!ctx.online) fail(Rule.TV_OFFLINE)
            copy(queue = listOf(order) + (queue - order))
                .advance(ResultKind.INTERRUPTED, ctx).copy(affected = order.id)
        }
    }
}
