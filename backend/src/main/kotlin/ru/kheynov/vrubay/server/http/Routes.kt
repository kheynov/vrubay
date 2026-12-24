package ru.kheynov.vrubay.server.http

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.application.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.*
import io.ktor.utils.io.readRemaining
import kotlinx.io.readString
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal const val BODY_LIMIT = 16384L

private suspend inline fun <reified T> ApplicationCall.body(): T {
    if (!request.contentType().match(ContentType.Application.Json)) reject("expected_json", 415)
    val data = receiveChannel().readRemaining(BODY_LIMIT + 1)
    if (data.request(BODY_LIMIT + 1)) reject("body_too_large", 413)
    return wire.decodeFromString(data.readString())
}

internal fun Route.sessionRoutes(config: Config, room: PartyEngine) {
    // Before authentication we have no trustworthy client identity behind a proxy.
    val guests = RequestBudget(60, 1.minutes)
    val pairings = RequestBudget(12, 1.minutes)
    post("/sessions/guest") {
        guests.take()
        val guest = call.body<Guest>()
        val existing = call.request.cookies[config.cookie]
        val session = withContext(Dispatchers.IO) { room.sessions.guest(guest, existing) }
        call.issue(config, session.token)
        call.respond(session.identity)
    }
    post("/pairings/owner/confirm") {
        pairings.take()
        val input = call.body<Pairing>()
        val existing = call.request.cookies[config.cookie]
        val session = withContext(Dispatchers.IO) { room.sessions.pair(input.token, existing) }
        call.issue(config, session.token)
        call.respond(session.identity)
    }
    get("/sessions/me") { call.respond(call.actor(config, room).identity) }
    post("/sessions/profile") {
        val session = call.actor(config, room)
        val profile = call.body<Guest>()
        call.respond(withContext(Dispatchers.IO) { room.rename(session, profile) })
    }
    get("/owner/devices") {
        val session = call.actor(config, room)
        call.respond(withContext(Dispatchers.IO) { room.sessions.devices(session) })
    }
    delete("/owner/devices/{deviceId}") {
        val session = call.actor(config, room)
        val id = call.parameter("deviceId")
        withContext(Dispatchers.IO) { room.sessions.unpair(session, id) }
        call.respond(HttpStatusCode.NoContent)
    }
    post("/sessions/logout") {
        val user = call.actor(config, room).identity
        if (user.role == Role.TV) reject("browser_required", 403)
        withContext(Dispatchers.IO) { room.sessions.logout(user) }
        call.issue(config, "", 0)
        call.respond(HttpStatusCode.NoContent)
    }
    post("/tv/pair") {
        val credential = call.tvCredential()
        withContext(Dispatchers.IO) { room.registerTv(credential) }
        call.respondText("{}", ContentType.Application.Json)
    }
    post("/tv/parties/open") {
        val user = call.actor(config, room).identity
        call.respond(withContext(Dispatchers.IO) { room.open(user) })
    }
}

internal fun Route.partyRoutes(config: Config, room: PartyEngine, videos: VideoCatalog) {
    val previews = RequestBudget(30, 1.minutes)
    val commands = RequestBudget(40, 10.seconds)
    suspend fun ApplicationCall.commandActor(): Identity {
        val actor = actor(config, room).identity
        commands.take(actor.profile.id)
        return actor
    }

    get("/videos/{videoId}/preview") {
        previews.take(call.actor(config, room).identity.profile.id)
        call.respond(videos.preview(call.parameter("videoId")))
    }
    get("/parties/current") {
        call.actor(config, room)
        call.respond(withContext(Dispatchers.IO) { room.current() })
    }
    route("/parties/{id}") {
        get("/history") {
            call.actor(config, room)
            val id = call.parameter("id")
            call.respond(withContext(Dispatchers.IO) { room.played(id) })
        }
        post("/requests") {
            val user = call.commandActor()
            val input = call.body<Request>()
            val id = call.parameter("id")
            call.respond(withContext(Dispatchers.IO) { room.enqueue(user, id, input) })
        }
        delete("/items/{itemId}") {
            val user = call.commandActor()
            val id = call.parameter("id")
            val item = call.parameter("itemId")
            val key = call.request.header("Idempotency-Key") ?: reject("missing_command_id")
            call.respond(withContext(Dispatchers.IO) { room.remove(user, id, item, key) })
        }
        post("/playback") {
            val user = call.commandActor()
            val id = call.parameter("id")
            val input = call.body<Transport>()
            call.respond(withContext(Dispatchers.IO) { room.playback(user, id, input) })
        }
        post("/queue-actions") {
            val user = call.commandActor()
            val id = call.parameter("id")
            val input = call.body<QueueAction>()
            call.respond(withContext(Dispatchers.IO) { room.edit(user, id, input) })
        }
        post("/finish") {
            val user = call.commandActor()
            val id = call.parameter("id")
            val input = call.body<Finish>()
            call.respond(withContext(Dispatchers.IO) { room.finish(user, id, input) })
        }
    }
    get("/history") {
        val user = call.actor(config, room).identity
        call.respond(withContext(Dispatchers.IO) { room.history.archive(user) })
    }
    get("/history/{id}") {
        val user = call.actor(config, room).identity
        val id = call.parameter("id")
        call.respond(withContext(Dispatchers.IO) { room.history.results(user, id) })
    }
}
