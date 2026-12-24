@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package ru.kheynov.vrubay.protocol

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

@Serializable
data class Item(
    val id: String, val videoId: String, val author: Profile, val createdAt: Long,
    val title: String? = null,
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
    @EncodeDefault(EncodeDefault.Mode.NEVER) val durationMs: Long? = null,
)

@Serializable
data class Party(
    val id: String,
    val startedAt: Long,
    val idleSince: Long? = startedAt,
    val revision: Long = 1,
    val current: Playback? = null,
    val queue: List<Item> = emptyList(),
)

@Serializable
data class Snapshot(
    val party: Party?,
    val tvOnline: Boolean,
    val version: Int = PROTOCOL_VERSION,
    // Null until the connected TV reports its display mode. Never persisted with the party.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val fullscreen: Boolean? = null,
)

@Serializable enum class Outcome { ENDED, FAILED, SKIPPED, REMOVED, INTERRUPTED, CANCELLED }
@Serializable data class ResultEntry(val item: Item, val outcome: Outcome, val at: Long)
@Serializable data class History(
    val id: String, val startedAt: Long, val endedAt: Long, val reason: String,
    val count: Int = 0, val authors: Int = 0, val avatars: List<String> = emptyList(),
)
