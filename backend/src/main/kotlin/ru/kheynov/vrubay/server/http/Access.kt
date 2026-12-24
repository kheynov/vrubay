package ru.kheynov.vrubay.server.http

import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.kheynov.vrubay.server.application.PartyEngine
import ru.kheynov.vrubay.server.application.SESSION_SECONDS
import ru.kheynov.vrubay.server.application.Session
import ru.kheynov.vrubay.server.application.digest
import ru.kheynov.vrubay.server.application.reject

internal fun ApplicationCall.issue(config: Config, value: String, expires: Int = SESSION_SECONDS) {
    response.cookies.append(Cookie(
        config.cookie, value, maxAge = expires, path = "/", httpOnly = true,
        secure = config.https, extensions = mapOf("SameSite" to "Strict"),
    ))
}

internal fun ApplicationCall.tvCredential(): String {
    val header = request.header(HttpHeaders.Authorization) ?: reject("unauthorized", 401)
    if (!header.matches(Regex("Bearer tv\\.[0-9a-f]{64}"))) reject("unauthorized", 401)
    // Only the native app registers a player. A browser session is never a TV session.
    if (request.header(HttpHeaders.Origin) != null || request.header(HttpHeaders.Cookie) != null) {
        reject("native_tv_required", 403)
    }
    return digest(header)
}

internal suspend fun ApplicationCall.actor(config: Config, room: PartyEngine): Session {
    val header = request.header(HttpHeaders.Authorization)
    if (header != null) return room.authenticateTv(tvCredential())
    val token = request.cookies[config.cookie] ?: reject("unauthorized", 401)
    return withContext(Dispatchers.IO) { room.sessions.authenticate(token) }
}

internal fun ApplicationCall.parameter(name: String) = parameters[name] ?: reject("missing_$name")

internal fun accessPolicy(config: Config) = createApplicationPlugin("VrubayOrigin") {
    // Build the socket allowlist from the configured origin, never the incoming Host.
    val socketOrigin = config.origin.replaceFirst("http", "ws")
    val policy = "default-src 'none'; script-src 'self'; style-src 'self'; " +
        "img-src 'self' https://i.ytimg.com; connect-src 'self' $socketOrigin; " +
        "manifest-src 'self'; worker-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"
    onCall { call ->
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header("X-Frame-Options", "DENY")
        call.response.header("Referrer-Policy", "no-referrer")
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header("Content-Security-Policy", if (call.request.path() == "/pair") {
            "default-src 'none'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
        } else policy)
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
    }
}
