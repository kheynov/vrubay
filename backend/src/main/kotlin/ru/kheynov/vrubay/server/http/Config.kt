package ru.kheynov.vrubay.server.http

import java.net.URI
import java.nio.file.Path

internal class Config(
    val origin: String,
    val tvToken: String,
    val webRoot: Path? = null,
) {
    val authority = URI(origin).rawAuthority
    val https = origin.startsWith("https://")
    val cookie = if (https) "__Host-vrubay" else "vrubay-local"

    init {
        val uri = URI(origin)
        require(uri.host != null && uri.userInfo == null && uri.path.isEmpty() &&
            uri.rawQuery == null && uri.rawFragment == null &&
            (https || (uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1")))) {
            "VRUBAY_ORIGIN must be an HTTPS origin without a trailing slash (HTTP only on localhost)"
        }
        require(tvToken.matches(Regex("[A-Za-z0-9_-]{32,128}"))) {
            "Set VRUBAY_TV_TOKEN to a random secret, for example: openssl rand -hex 32"
        }
    }
}
