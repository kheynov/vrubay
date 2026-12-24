package ru.kheynov.vrubay.server.http

import ru.kheynov.vrubay.protocol.ServerAddress
import java.nio.file.Path

internal class Config(input: String, val webRoot: Path? = null) {
    private val address = ServerAddress.parse(input, allowLoopback = true)
    val origin = address.origin
    val authority = address.authority
    val https = address.secure
    val cookie = if (https) "__Host-vrubay-v2" else "vrubay-local-v2"

    init { require(input == origin) { "Expected canonical VRUBAY_ORIGIN: $origin" } }
}
