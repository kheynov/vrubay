package ru.kheynov.vrubay.server.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ru.kheynov.vrubay.core.*
import ru.kheynov.vrubay.core.Target
import java.time.Duration
import java.time.Instant

// Storage has its own schema. No network DTOs or wire defaults in the SQLite document.
@Serializable
internal data class StoredOrder(
    val id: String, val media: String, val live: Boolean, val title: String?,
    val author: String, val name: String, val emoji: String, val added: Long,
) {
    constructor(order: Order) : this(
        order.id.value, order.media.externalId, order.media.live, order.title,
        order.author.id.value, order.author.name, order.author.emoji, order.createdAt.toEpochMilli(),
    )

    fun restore() = Order(ItemId(id), Media(media, live), Author(UserId(author), name, emoji),
        Instant.ofEpochMilli(added), title)
}

@Serializable
private data class StoredAttempt(
    val item: StoredOrder, val attempt: String, val observed: String, val target: String,
    val offset: Long?, val length: Long?,
) {
    constructor(value: Attempt) : this(
        StoredOrder(value.order), value.id.value, value.observed.name, value.target.name,
        (value.timeline as? Timeline.OnDemand)?.position?.toMillis(),
        (value.timeline as? Timeline.OnDemand)?.length?.toMillis(),
    )

    fun restore(progress: Long?) = Attempt(
        item.restore(), AttemptId(attempt), Observed.valueOf(observed), Target.valueOf(target),
        if (item.live) Timeline.Live else Timeline.OnDemand(
            Duration.ofMillis(progress ?: checkNotNull(offset)), length?.let(Duration::ofMillis),
        ),
    )
}

@Serializable
private data class PartyDocument(
    val format: Int, val idle: Long?, val revision: Long, val queueRevision: Long,
    val playing: StoredAttempt?, val waiting: List<StoredOrder>,
)

internal fun PartyState.document() = Json.encodeToString(PartyDocument(
    1, idleSince?.toEpochMilli(), revision, queueRevision, current?.let(::StoredAttempt), queue.map(::StoredOrder),
))

internal fun restoreParty(id: String, started: Long, document: String, progress: Long?): PartyState {
    val stored = Json.decodeFromString<PartyDocument>(document)
    check(stored.format == 1) { "Unsupported party document" }
    return PartyState(PartyId(id), Instant.ofEpochMilli(started), stored.idle?.let(Instant::ofEpochMilli),
        stored.revision, stored.queueRevision, stored.playing?.restore(progress), stored.waiting.map { it.restore() })
}
