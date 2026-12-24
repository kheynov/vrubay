package ru.kheynov.vrubay.protocol

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
data class Item(
    val id: String, val videoId: String, val author: Profile, val createdAt: Long,
    val title: String? = null,
    val isLive: Boolean = false,
)

@Serializable enum class PlayerState { LOADING, PLAYING, PAUSED, BLOCKED, OFFLINE }

@Serializable enum class Desired { PLAY, PAUSE }

@Serializable
data class Playback(
    val item: Item,
    val attemptId: String,
    val reported: PlayerState = PlayerState.LOADING,
    val desired: Desired = Desired.PLAY,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
)

@Serializable
data class Party(
    val id: String,
    val startedAt: Long,
    val idleSince: Long? = startedAt,
    val revision: Long = 1,
    val current: Playback? = null,
    val queue: List<Item> = emptyList(),
    val queueRevision: Long = 1,
)

@Serializable enum class CaptionState { ON, OFF, UNAVAILABLE }

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Snapshot(
    val party: Party?,
    val tvOnline: Boolean,
    val version: Int = PROTOCOL_VERSION,
    // Null until the connected TV reports its display mode. Never persisted with the party.
    val fullscreen: Boolean? = null,
    // Older v2 TVs reject unknown fields and never report a caption state.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val captions: CaptionState? = null,
)

@Serializable enum class Outcome { ENDED, FAILED, SKIPPED, REMOVED, INTERRUPTED, CANCELLED }
@Serializable data class ResultEntry(val item: Item, val outcome: Outcome, val at: Long)
@Serializable data class History(
    val id: String, val startedAt: Long, val endedAt: Long, val reason: String,
    val count: Int = 0, val authors: Int = 0, val avatars: List<String> = emptyList(),
)
