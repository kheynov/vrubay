package ru.kheynov.vrubay.protocol

import kotlinx.serialization.Serializable

@Serializable data class Request(val commandId: String, val url: String)

@Serializable enum class Control { PLAY, PAUSE, SEEK, SKIP, FULLSCREEN, SHOW_QUEUE }

@Serializable
data class Transport(
    val commandId: String,
    val itemId: String,
    val attemptId: String,
    val action: Control,
    val positionMs: Long? = null,
)

@Serializable enum class Edit { MOVE, NEXT, NOW, CLEAR }

@Serializable
data class QueueAction(
    val commandId: String,
    val queueRevision: Long,
    val action: Edit,
    val itemId: String? = null,
    val index: Int? = null,
    val confirm: Boolean = false,
)

@Serializable data class Finish(val commandId: String, val confirm: Boolean)

@Serializable data class Ack(val partyId: String, val revision: Long, val itemId: String? = null)
