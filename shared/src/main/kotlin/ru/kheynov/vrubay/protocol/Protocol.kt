package ru.kheynov.vrubay.protocol

import kotlinx.serialization.json.Json

const val PROTOCOL_VERSION = 1
const val MAX_POSITION_MS = 86_400_000L

val wire = Json { encodeDefaults = true }
