package ru.kheynov.vrubay.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Only the active TV connection can send these. All three identifiers must match.
@Serializable
enum class EventType { Started, Paused, Position, Ended, Failed, AutoplayBlocked, PlayerError, Fullscreen, Windowed, SeekApplied, SeekFailed }

@Serializable enum class SeekStatus { APPLIED, FAILED, SUPERSEDED }

@Serializable
data class TvEvent(
    val type: EventType,
    val partyId: String,
    val itemId: String,
    val attemptId: String,
    val positionMs: Long? = null,
    val durationMs: Long? = null,
    val commandId: String? = null,
)

@Serializable
sealed interface ServerMessage {
    @Serializable @SerialName("PartySnapshot")
    data class State(val snapshot: Snapshot) : ServerMessage

    @Serializable @SerialName("PartyFinished")
    data class Finished(val partyId: String, val reason: String) : ServerMessage

    @Serializable @SerialName("Position")
    data class Position(
        val partyId: String, val itemId: String, val attemptId: String, val positionMs: Long,
    ) : ServerMessage

    // Browsers only: intent, not the position observed by the player.
    @Serializable @SerialName("SeekRequested")
    data class SeekRequested(
        val partyId: String,
        val itemId: String,
        val attemptId: String,
        val commandId: String,
        val positionMs: Long,
        val revision: Long,
    ) : ServerMessage

    @Serializable @SerialName("SeekResult")
    data class SeekResult(
        val partyId: String, val itemId: String, val attemptId: String, val commandId: String,
        val status: SeekStatus, val positionMs: Long,
    ) : ServerMessage

    @Serializable @SerialName("Load")
    data class Load(val partyId: String, val playback: Playback) : ServerMessage

    @Serializable @SerialName("PlaybackCommand")
    data class Command(val partyId: String, val command: Transport) : ServerMessage

    @Serializable @SerialName("Stop")
    data class Stop(val partyId: String) : ServerMessage

    @Serializable @SerialName("RequestFailed")
    data class Failure(val itemId: String) : ServerMessage

    @Serializable @SerialName("Error")
    data class Error(val error: String) : ServerMessage
}
