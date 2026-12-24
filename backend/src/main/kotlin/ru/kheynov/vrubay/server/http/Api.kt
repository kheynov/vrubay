package ru.kheynov.vrubay.server.http

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.application.PartyEngine
import ru.kheynov.vrubay.server.application.VideoCatalog
import ru.kheynov.vrubay.server.application.ProblemException
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.http.content.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import kotlinx.coroutines.*
import kotlinx.serialization.SerializationException
import kotlin.time.Duration.Companion.seconds

internal fun Application.api(config: Config, room: PartyEngine, videos: VideoCatalog) {
    install(ContentNegotiation) { json(wire) }
    install(StatusPages) {
        exception<ProblemException> { call, error ->
            call.respond(HttpStatusCode.fromValue(error.status), Problem(error.error))
        }
        exception<SerializationException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, Problem("invalid_json"))
        }
        exception<Throwable> { call, cause ->
            if (cause is CancellationException) throw cause
            call.application.log.error("Request failed: ${cause.javaClass.name}")
            call.respond(HttpStatusCode.InternalServerError, Problem("internal_error"))
        }
    }
    install(accessPolicy(config))
    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 20.seconds
        maxFrameSize = BODY_LIMIT
    }
    val logger = log
    launch(Dispatchers.IO) {
        while (isActive) {
            delay(10_000)
            try {
                room.tick()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logger.error("Timer failed: ${e.javaClass.name}")
            }
        }
    }
    routing {
        get("/health") { call.respond(mapOf("status" to "ok")) }
        ownerPairing()
        route("/api/v2") {
            get("/info") { call.respond(ServerInfo("vrubay", PROTOCOL_VERSION)) }
            sessionRoutes(config, room)
            partyRoutes(config, room, videos)
        }
        webSocket("/ws") { sync(config, room) }
        val webRoot = config.webRoot
        if (webRoot == null) {
            get("/share") { call.respondResource("public/index.html") }
            staticResources("/", "public")
        } else {
            get("/share") { call.respondFile(webRoot.resolve("index.html").toFile()) }
            staticFiles("/", webRoot.toFile())
        }
    }
}
