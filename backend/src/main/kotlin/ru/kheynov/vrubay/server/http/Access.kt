package ru.kheynov.vrubay.server.http

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.application.*
import ru.kheynov.vrubay.server.domain.reject
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.coroutines.*
import java.security.MessageDigest

internal fun ApplicationCall.issue(config: Config, value: String, expires: Int = SESSION_SECONDS) {
    response.cookies.append(Cookie(
        config.cookie, value, maxAge = expires, path = "/", httpOnly = true,
        secure = config.https, extensions = mapOf("SameSite" to "Strict"),
    ))
}

internal fun ApplicationCall.tvCredential(config: Config): String {
    val header = request.header(HttpHeaders.Authorization) ?: reject("unauthorized", 401)
    if (!header.matches(Regex("Bearer tv\\.[0-9a-f]{64}"))) reject("unauthorized", 401)
    // Only the native app registers a player. A browser session is never a TV session.
    if (request.header(HttpHeaders.Origin) != null || request.header(HttpHeaders.Cookie) != null) {
        reject("native_tv_required", 403)
    }
    return digest(config.tvToken + ":" + header)
}

internal suspend fun ApplicationCall.actor(config: Config, room: Room): Session {
    val header = request.header(HttpHeaders.Authorization)
    if (header != null) {
        if (!MessageDigest.isEqual(header.toByteArray(), "Bearer ${config.tvToken}".toByteArray())) {
            return room.authenticateTv(tvCredential(config))
        }
        return Session("", television)
    }
    val token = request.cookies[config.cookie] ?: reject("unauthorized", 401)
    return withContext(Dispatchers.IO) { room.authenticate(token) }
}

internal fun ApplicationCall.parameter(name: String) = parameters[name] ?: reject("missing_$name")

internal fun accessPolicy(config: Config) = createApplicationPlugin("VrubayOrigin") {
    onCall { call ->
        val host = call.request.header(HttpHeaders.Host)
        if (!host.equals(config.authority, ignoreCase = true)) reject("host_forbidden", 403)
        val origin = call.request.header(HttpHeaders.Origin)
        val browser = call.request.header(HttpHeaders.Authorization) == null
        val write = call.request.httpMethod !in setOf(HttpMethod.Get, HttpMethod.Head)
        val socket = call.request.header(HttpHeaders.Upgrade).equals("websocket", ignoreCase = true)
        if ((origin != null && origin != config.origin) ||
            (browser && (write || socket || call.request.path() == "/ws") && origin == null)) {
            reject("origin_forbidden", 403)
        }
        call.response.header("Referrer-Policy", "no-referrer")
        call.response.header(HttpHeaders.CacheControl, "no-store")
    }
}
