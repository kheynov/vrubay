package ru.kheynov.vrubay.core

import java.time.Duration
import java.time.Instant

@JvmInline value class PartyId(val value: String)
@JvmInline value class ItemId(val value: String)
@JvmInline value class AttemptId(val value: String)
@JvmInline value class CommandId(val value: String)
@JvmInline value class UserId(val value: String)

data class Author(val id: UserId, val name: String, val emoji: String)
data class Media(val externalId: String, val live: Boolean)
data class Order(val id: ItemId, val media: Media, val author: Author, val createdAt: Instant, val title: String? = null)

val idleTimeout: Duration = Duration.ofHours(24)
val maxPosition: Duration = Duration.ofDays(1)

sealed interface Timeline {
    data object Live : Timeline
    data class OnDemand(val position: Duration = Duration.ZERO, val length: Duration? = null) : Timeline {
        init {
            require(position in Duration.ZERO..maxPosition)
            require(length == null || (!length.isZero && length in Duration.ZERO..maxPosition))
        }
    }
}

enum class Target { PLAY, PAUSE }
enum class Observed { LOADING, PLAYING, PAUSED, BLOCKED, OFFLINE }
enum class ResultKind { ENDED, FAILED, SKIPPED, REMOVED, INTERRUPTED, CANCELLED }

data class Attempt(
    val order: Order,
    val id: AttemptId,
    val observed: Observed = Observed.LOADING,
    val target: Target = Target.PLAY,
    val timeline: Timeline = if (order.media.live) Timeline.Live else Timeline.OnDemand(),
) {
    init { require(order.media.live == (timeline is Timeline.Live)) }
}

data class PartyState(
    val id: PartyId,
    val startedAt: Instant,
    val idleSince: Instant? = startedAt,
    val revision: Long = 1,
    val queueRevision: Long = 1,
    val current: Attempt? = null,
    val queue: List<Order> = emptyList(),
) {
    fun matching(item: ItemId, attempt: AttemptId): Attempt =
        current?.takeIf { it.order.id == item && it.id == attempt } ?: fail(Rule.STALE_ITEM)

    fun mapOrders(transform: (Order) -> Order): PartyState = copy(
        current = current?.let { it.copy(order = transform(it.order)) },
        queue = queue.map(transform),
    )

    // startedAt marks the current history window, not the lifetime of the queue.
    fun historyDeadline(): Instant? = idleSince?.takeUnless { it < startedAt }?.plus(idleTimeout)
}

enum class Rule {
    TV_OFFLINE, STALE_ITEM, STALE_REVISION, LIVE_NOT_SEEKABLE, DISPLAY_UNAVAILABLE, CAPTIONS_UNAVAILABLE,
    INVALID_POSITION, INVALID_INDEX, NOT_WAITING, NOT_AUTHOR, OWNER_REQUIRED,
}

class RuleViolation(val rule: Rule) : RuntimeException(rule.name)
internal fun fail(reason: Rule): Nothing = throw RuleViolation(reason)
