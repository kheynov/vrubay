package ru.kheynov.vrubay.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable

@Serializable data class ServerInfo(val application: String, val protocolVersion: Int)
@Serializable data class VideoPreview(val title: String? = null, val channel: String? = null)

const val PROTOCOL_VERSION = 2
const val MAX_POSITION_MS = 86_400_000L

val wire = Json { encodeDefaults = true }
