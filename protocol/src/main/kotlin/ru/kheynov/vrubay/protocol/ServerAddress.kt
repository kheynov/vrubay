package ru.kheynov.vrubay.protocol

import java.net.URI

/** No DNS lookup. Unencrypted connections require a literal, canonical private IPv4. */
class ServerAddress private constructor(val origin: String, val authority: String, val secure: Boolean) {
    companion object {
        fun parse(input: String, allowLoopback: Boolean = false): ServerAddress {
            val value = input.trim()
            val uri = URI.create(if ("://" in value) value else "http://$value")
            val host = requireNotNull(uri.host).lowercase()
            val scheme = uri.scheme.lowercase()
            require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
            require(uri.rawPath in listOf("", "/") && !uri.rawAuthority.endsWith(':'))
            require(uri.port == -1 || uri.port in 1..65535)
            val secure = scheme == "https"
            val local = allowLoopback && host in setOf("localhost", "127.0.0.1")
            require(secure || scheme == "http" && (local || privateV4(host) && (uri.port != -1 || "://" in value)))
            val defaultPort = if (secure) 443 else 80
            val authority = if (uri.port in listOf(-1, defaultPort)) host else "$host:${uri.port}"
            return ServerAddress("$scheme://$authority", authority, secure)
        }

        private fun privateV4(host: String): Boolean {
            val parts = host.split('.')
            if (parts.size != 4) return false
            val bytes = parts.map { part ->
                part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return false
            }
            return bytes[0] == 10 || bytes[0] == 172 && bytes[1] in 16..31 || bytes[0] == 192 && bytes[1] == 168
        }
    }
}
