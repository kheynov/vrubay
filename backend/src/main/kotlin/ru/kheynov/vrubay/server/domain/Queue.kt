package ru.kheynov.vrubay.server.domain

import ru.kheynov.vrubay.protocol.*

internal data class ItemOutcome(val item: Item, val outcome: Outcome)

internal data class Change(
    val party: Party,
    val itemId: String? = null,
    val finishReason: String? = null,
    val transport: Transport? = null,
    val results: List<ItemOutcome> = emptyList(),
)

internal fun promote(party: Party, online: Boolean): Party {
    if (!online || party.current != null || party.queue.isEmpty()) return party
    return party.copy(current = Playback(party.queue.first(), newId()), queue = party.queue.drop(1))
}

internal fun end(party: Party, reason: String) = Change(
    party,
    finishReason = reason,
    results = buildList {
        party.current?.let { add(ItemOutcome(it.item, Outcome.INTERRUPTED)) }
        party.queue.forEach { add(ItemOutcome(it, Outcome.CANCELLED)) }
    },
)

internal fun advance(party: Party, outcome: Outcome, now: Long): Change {
    val item = party.current?.item ?: reject("stale_item", 409)
    val next = promote(party.copy(current = null, idleSince = now), online = true)
    return Change(next, item.id, results = listOf(ItemOutcome(item, outcome)))
}

internal fun removeItem(party: Party, user: Identity, itemId: String): Change {
    val item = party.queue.find { it.id == itemId } ?: reject("not_waiting", 409)
    if (user.role != Role.OWNER && user.profile.id != item.author.id) reject("not_author", 403)
    return Change(party.copy(queue = party.queue - item), item.id, results = listOf(ItemOutcome(item, Outcome.REMOVED)))
}

internal fun editQueue(party: Party, request: QueueAction, online: Boolean, now: Long): Change {
    if (party.revision != request.revision) reject("stale_revision", 409)
    if (request.action == Edit.CLEAR) {
        if (!request.confirm) reject("confirmation_required")
        return Change(party.copy(queue = emptyList()), results = party.queue.map { ItemOutcome(it, Outcome.REMOVED) })
    }
    val item = party.queue.find { it.id == request.itemId } ?: reject("not_waiting", 409)
    val queue = party.queue.toMutableList()
    queue.remove(item)
    val index = if (request.action == Edit.MOVE) request.index ?: reject("index_required") else 0
    if (index !in 0..queue.size) reject("invalid_index")
    queue.add(index, item)
    val reordered = party.copy(queue = queue)
    if (request.action != Edit.NOW) return Change(reordered, item.id)
    if (!request.confirm) reject("confirmation_required")
    if (!online) reject("tv_offline", 409)
    return advance(reordered, Outcome.INTERRUPTED, now).copy(itemId = item.id)
}

internal fun Party.mapItems(transform: (Item) -> Item): Party = copy(
    current = current?.let { it.copy(item = transform(it.item)) },
    queue = queue.map(transform),
)
