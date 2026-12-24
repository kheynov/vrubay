package ru.kheynov.vrubay.server

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.application.*
import ru.kheynov.vrubay.server.data.Database
import ru.kheynov.vrubay.server.http.Config
import ru.kheynov.vrubay.server.http.api
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.nio.file.Files
import java.time.Duration
import kotlin.time.Duration.Companion.seconds
import ru.kheynov.vrubay.server.http.RequestBudget
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.*

private class Listener : WebSocket.Listener {
    private val frames = LinkedBlockingQueue<String>()
    private val buffer = StringBuilder()
    override fun onText(ws: WebSocket, data: CharSequence, last: Boolean): Nothing? {
        buffer.append(data)
        if (last) {
            frames.add(buffer.toString())
            buffer.clear()
        }
        ws.request(1)
        return null
    }

    override fun onClose(ws: WebSocket, statusCode: Int, reason: String): Nothing? {
        frames.add("closed:$statusCode")
        return null
    }

    fun read() = frames.poll(5, TimeUnit.SECONDS) ?: error("No websocket frame")
    fun next(): ServerMessage = wire.decodeFromString(read())
}

class ApiTest {
    private val root = Files.createTempDirectory("vrubay-http-")
    private val db = Database(root.resolve("test.sqlite"))
    private val room = PartyEngine(db)
    private val host = "127.0.0.1"
    private val port = ServerSocket(0, 0, InetAddress.getByName(host)).use { it.localPort }
    private val origin = "http://$host:$port"
    private val device = "tv." + "a".repeat(64)
    private val config = Config(origin)
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build()
    private val lookups = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val videos = VideoCatalog { id ->
        lookups.add(id)
        VideoPreview("Пример", "Канал")
    }
    private val server = embeddedServer(Netty, host = host, port = port) {
        api(config, room, videos)
    }.start(wait = false)

    @AfterTest fun close() {
        server.stop(100, 1000)
        db.close()
        root.toFile().deleteRecursively()
    }

    private fun request(
        path: String, data: String? = null, cookie: String? = null,
        token: String? = null, source: String? = origin, method: String = if (data == null) "GET" else "POST",
    ): HttpResponse<String> {
        val req = HttpRequest.newBuilder(URI("$origin/api/v2$path"))
            .timeout(Duration.ofSeconds(6)).header("Content-Type", "application/json")
        if (cookie != null) req.header("Cookie", cookie)
        if (token != null) req.header("Authorization", "Bearer $token")
        if (source != null) req.header("Origin", source)
        req.method(method, if (data == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(data))
        return client.send(req.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun guest(): String {
        val response = request("/sessions/guest", wire.encodeToString(Guest("Саша", "🐱")))
        assertEquals(200, response.statusCode(), response.body())
        val header = response.headers().firstValue("set-cookie").get()
        assertTrue(header.contains("HttpOnly", true))
        assertTrue(header.contains("SameSite=Strict", true))
        return header.substringBefore(';')
    }

    private fun socket(listener: Listener, cookie: String? = null): WebSocket {
        val builder = client.newWebSocketBuilder()
        if (cookie == null) builder.header("Authorization", "Bearer $device")
        else builder.header("Cookie", cookie).header("Origin", origin)
        return builder.buildAsync(URI("ws://$host:$port/ws?version=$PROTOCOL_VERSION"), listener).get(5, TimeUnit.SECONDS)
    }

    @Test fun browserPolicyUsesConfiguredHostAndKeepsPairingIsolated() {
        fun page(path: String) = client.send(
            HttpRequest.newBuilder(URI("$origin$path")).GET().build(), HttpResponse.BodyHandlers.discarding()
        ).headers()
        val api = request("/info").headers()
        assertEquals("nosniff", api.firstValue("X-Content-Type-Options").get())
        assertEquals("DENY", api.firstValue("X-Frame-Options").get())
        val policy = api.firstValue("Content-Security-Policy").get()
        assertTrue("connect-src 'self' ws://$host:$port;" in policy)
        assertTrue("frame-ancestors 'none'" in policy)
        assertFalse("unsafe-inline" in policy)
        val pairing = page("/pair").allValues("Content-Security-Policy").single()
        assertTrue("form-action 'none'" in pairing)
        assertFalse("ytimg" in pairing)
    }

    @Test fun budgetIsPerProfileAndRefillsAsRequestsExpire() {
        var time = 0L
        val budget = RequestBudget(2, 10.seconds) { time }
        budget.take("guest")
        time = 1.seconds.inWholeNanoseconds
        budget.take("guest")
        budget.take("other")
        assertEquals(429, assertFailsWith<ProblemException> { budget.take("guest") }.status)
        time = 10.seconds.inWholeNanoseconds
        budget.take("guest")
        assertEquals(429, assertFailsWith<ProblemException> { budget.take("guest") }.status)
    }

    @Test fun profileTextRoundTripsAsDataWithoutAffectingOtherSessions() {
        val first = guest()
        val second = guest()
        val name = "O’Neil & D'Angelo <дуэт>;"
        val profile = wire.encodeToString(Guest(name, "🎤"))
        assertEquals(200, request("/sessions/profile", profile, first).statusCode())
        fun me(cookie: String) = wire.decodeFromString<Identity>(request("/sessions/me", cookie = cookie).body())
        assertEquals(name, me(first).profile.name)
        assertEquals("Саша", me(second).profile.name)
        assertEquals(Role.GUEST, me(first).role)
    }

    @Test fun probeDisclosesOnlyProtocolAndDoesNotStartPlayback() {
        val response = request("/info", source = null)
        assertEquals(200, response.statusCode())
        assertEquals(ServerInfo("vrubay", 2), wire.decodeFromString<ServerInfo>(response.body()))
        assertNull(room.current().party!!.current)
        assertFalse(room.current().tvOnline)
    }

    @Test fun missingOrWrongSocketVersionCannotConnect() {
        val cookie = guest()
        for (query in listOf("", "?version=999")) {
            val listener = Listener()
            val ws = client.newWebSocketBuilder().header("Cookie", cookie).header("Origin", origin)
                .buildAsync(URI("ws://$host:$port/ws$query"), listener).get(5, TimeUnit.SECONDS)
            try { assertEquals("closed:1002", listener.read()) } finally { ws.abort() }
        }
    }

    @Test fun guestHistoryIsRestrictedToTheActiveParty() {
        val cookie = guest()
        val id = room.current().party!!.id
        val tv = room.connect(room.testTv())
        val recent = "/parties/$id/history"
        assertEquals(401, request(recent).statusCode())
        assertEquals("[]", request(recent, cookie = cookie).body())
        val order = wire.encodeToString(Request("a", VIDEO))
        assertEquals(200, request("/parties/$id/requests", order, cookie).statusCode())
        room.event(tv, event(room.current().party!!, EventType.Ended))
        val response = request(recent, cookie = cookie)
        assertEquals(200, response.statusCode())
        assertEquals(Outcome.ENDED, wire.decodeFromString<List<ResultEntry>>(response.body()).single().outcome)
        val owner = room.sessions.pair(db.issuePairing(System.currentTimeMillis()), null).identity
        assertEquals(409, request("/parties/unknown/history", cookie = cookie).statusCode())
        assertTrue(request("/parties/$id/finish", "{}", cookie).statusCode() in listOf(404, 405))
        assertEquals(403, request("/history", cookie = cookie).statusCode())
        assertEquals(403, request("/history/$id", cookie = cookie).statusCode())
        assertEquals(1, room.results(owner, id).size)
    }

    @Test fun previewLimitDoesNotAffectOtherGuestsOrSessionReads() {
        val path = "/videos/kXYiU_JCYtU/preview"
        val first = guest()
        val second = guest()
        repeat(30) { assertEquals(200, request(path, cookie = first).statusCode()) }
        val limited = request(path, cookie = first)
        assertEquals(429, limited.statusCode())
        assertEquals(Problem("rate_limited"), wire.decodeFromString<Problem>(limited.body()))
        assertEquals(200, request("/sessions/me", cookie = first).statusCode())
        assertEquals(200, request(path, cookie = second).statusCode())
    }

    @Test fun previewRequiresLoginAndNeverCreatesAnOrder() {
        val path = "/videos/kXYiU_JCYtU/preview"
        assertEquals(401, request(path).statusCode())
        val cookie = guest()
        assertEquals(400, request("/videos/bad/preview", cookie = cookie).statusCode())
        assertTrue(lookups.isEmpty())
        val before = room.current()
        repeat(2) {
            val reply = request(path, cookie = cookie)
            assertEquals(200, reply.statusCode())
            assertEquals(VideoPreview("Пример", "Канал"), wire.decodeFromString<VideoPreview>(reply.body()))
        }
        assertEquals(listOf("kXYiU_JCYtU"), lookups.toList())
        assertEquals(before, room.current())
    }

    @Test fun onlyDirectVideoLinksCanEnterTheQueue() {
        val cookie = guest()
        val before = room.current()
        val order = "/parties/${before.party!!.id}/requests"
        for (link in listOf(
            "https://music.yandex.ru/track/19100109",
            "https://music.yandex.ru/album/3147750/track/19100109?utm_source=share",
        )) {
            val rejected = request(order, wire.encodeToString(Request("1", link)), cookie)
            assertEquals(400, rejected.statusCode())
            assertEquals("invalid_link", wire.decodeFromString<Problem>(rejected.body()).error)
        }
        assertEquals(before, room.current())
        assertTrue(lookups.isEmpty())
        val id = "kXYiU_JCYtU"
        val input = Request("2", "https://music.youtube.com/watch?v=$id&list=LL")
        assertEquals(200, request(order, wire.encodeToString(input), cookie).statusCode())
        assertEquals(id, room.current().party!!.queue.single().videoId)
    }

    @Test fun onlyOwnersCanListOrRevokeOtherDevices() {
        val guest = guest()
        fun pair(): String {
            val pairing = wire.encodeToString(Pairing(db.issuePairing(System.currentTimeMillis())))
            val result = request("/pairings/owner/confirm", pairing)
            assertEquals(200, result.statusCode())
            return result.headers().firstValue("set-cookie").get().substringBefore(';')
        }
        val a = pair()
        val b = pair()
        val rename = request("/sessions/profile", wire.encodeToString(Guest("Катя", "⚡")), b)
        val phone = wire.decodeFromString<Identity>(rename.body())
        assertEquals(Role.OWNER, phone.role)
        val path = "/owner/devices"
        val target = path + "/" + phone.profile.id
        val devices = request(path, cookie = a)
        assertEquals(2, wire.decodeFromString<List<OwnerDevice>>(devices.body()).size)
        assertFalse(devices.body().contains("token"))
        assertEquals(403, request(path, cookie = guest).statusCode())
        assertEquals(403, request(target, cookie = guest, method = "DELETE").statusCode())
        assertEquals(400, request(target, cookie = b, method = "DELETE").statusCode())
        assertEquals(204, request(target, cookie = a, method = "DELETE").statusCode())
        assertEquals(401, request("/history", cookie = b).statusCode())
        assertEquals(200, request("/history", cookie = a).statusCode())
    }

    @Test fun rolesOriginAndOwnerPairing() {
        val profile = wire.encodeToString(Guest("Саша", "🐱"))
        assertEquals(403, request("/sessions/guest", profile, source = "https://other.invalid").statusCode())
        assertEquals(403, request("/sessions/guest", profile, source = null).statusCode())
        assertEquals(400, request("/sessions/guest", """{"role":"TV","name":"me","emoji":"x"}""").statusCode())
        assertEquals(413, request("/sessions/guest", "x".repeat(17000)).statusCode())
        assertEquals(401, request("/parties/current").statusCode())
        val cookie = guest()
        assertEquals(403, request("/tv/parties/open", "", cookie).statusCode())
        assertEquals(401, request("/tv/parties/open", "", token = "wrong").statusCode())
        assertEquals(403, request("/history", cookie = cookie).statusCode())
        val pairing = wire.encodeToString(Pairing(db.issuePairing(System.currentTimeMillis())))
        val owner = request("/pairings/owner/confirm", pairing, cookie)
        assertEquals(200, owner.statusCode())
        assertEquals(Role.OWNER, wire.decodeFromString<Identity>(owner.body()).role)
        val adminCookie = owner.headers().firstValue("set-cookie").get().substringBefore(';')
        assertEquals(200, request("/history", cookie = adminCookie).statusCode())
        assertEquals(401, request("/history", cookie = cookie).statusCode())
        assertEquals(403, request("/pairings/owner/confirm", pairing).statusCode())
        assertEquals(204, request("/sessions/logout", "", adminCookie).statusCode())
        assertEquals(401, request("/history", cookie = adminCookie).statusCode())
    }

    @Test fun nativeTvCanJoinDirectlyButBrowserCannotClaimThePlayerOrGainOwnerRights() {
        val token = "tv." + "a".repeat(64)
        val cookie = guest()
        assertEquals(401, request("/tv/pair", "{}", cookie).statusCode())
        assertEquals(401, request("/tv/pair", "{}", token = "bad", source = null).statusCode())
        assertEquals(403, request("/tv/pair", "{}", token = token).statusCode())
        assertEquals(403, request("/tv/pair", "{}", cookie, token, source = null).statusCode())
        assertEquals(401, request("/tv/parties/open", "{}", token = token, source = null).statusCode())
        val registered = request("/tv/pair", "{}", token = token, source = null)
        assertEquals(200, registered.statusCode())
        assertEquals("{}", registered.body())
        assertEquals(200, request("/tv/parties/open", "{}", token = token, source = null).statusCode())
        assertEquals(403, request("/history", token = token, source = null).statusCode())
        assertEquals(403, request("/history", cookie = cookie).statusCode())
    }

    private fun openParty(): Snapshot {
        assertEquals(401, request("/tv/parties/open", "", token = secret(), source = null).statusCode())
        assertEquals(200, request("/tv/pair", "{}", token = device, source = null).statusCode())
        val open = request("/tv/parties/open", "", token = device, source = null)
        assertEquals(200, open.statusCode(), open.body())
        return wire.decodeFromString<Snapshot>(open.body())
    }

    @Test fun browserConnectedBeforeTvReceivesOnlineUpdate() {
        val cookie = guest()
        val initial = openParty()
        val browserEvents = Listener()
        val browser = socket(browserEvents, cookie)
        var tv: WebSocket? = null
        try {
            assertFalse(initial.tvOnline)
            assertEquals(initial, assertIs<ServerMessage.State>(browserEvents.next()).snapshot)

            val tvEvents = Listener()
            tv = socket(tvEvents)
            val online = assertIs<ServerMessage.State>(tvEvents.next())
            assertTrue(online.snapshot.tvOnline)
            assertEquals(online, browserEvents.next())
        } finally {
            tv?.abort()
            browser.abort()
        }
    }

    @Test fun twoSocketsAndRestDriveOneRealServer() {
        val cookie = guest()
        val id = openParty().party!!.id
        val tvEvents = Listener()
        val tv = socket(tvEvents)
        var browser: WebSocket? = null
        try {
            // The WebSocket handshake can finish before PartyEngine.connect registers the TV.
            val online = assertIs<ServerMessage.State>(tvEvents.next())
            assertTrue(online.snapshot.tvOnline)

            val browserEvents = Listener()
            browser = socket(browserEvents, cookie)
            assertEquals(online, browserEvents.next())
            val path = "/parties/$id"
            val add = wire.encodeToString(Request("1", VIDEO))
            assertEquals(400, request("$path/requests", wire.encodeToString(Request("bad", "Numb")), cookie).statusCode())
            val response = request("$path/requests", add, cookie)
            assertEquals(200, response.statusCode(), response.body())
            val result = wire.decodeFromString<Ack>(response.body())
            assertEquals(response.body(), request("$path/requests", add, cookie).body())
            val load = assertIs<ServerMessage.Load>(tvEvents.next())
            assertEquals(result.itemId, load.playback.item.id)
            assertIs<ServerMessage.State>(tvEvents.next())
            val current = assertIs<ServerMessage.State>(browserEvents.next()).snapshot.party!!
            assertEquals(PlayerState.LOADING, current.current!!.reported)
            fun send(type: EventType, ms: Long? = null) {
                tv.sendText(wire.encodeToString(event(current, type, ms)), true).join()
            }
            send(EventType.Started)
            val playing = assertIs<ServerMessage.State>(browserEvents.next()).snapshot.party!!
            assertEquals(PlayerState.PLAYING, playing.current!!.reported)
            assertIs<ServerMessage.State>(tvEvents.next())
            send(EventType.Position, 2000)
            assertEquals(2000L, assertIs<ServerMessage.Position>(browserEvents.next()).positionMs)
            assertIs<ServerMessage.Position>(tvEvents.next())
            val pause = Transport("pause", load.playback.item.id, load.playback.attemptId, Control.PAUSE)
            assertEquals(200, request("$path/playback", wire.encodeToString(pause), cookie).statusCode())
            assertEquals(pause, assertIs<ServerMessage.Command>(tvEvents.next()).command)
            assertIs<ServerMessage.State>(tvEvents.next())
            assertIs<ServerMessage.State>(browserEvents.next())
            send(EventType.Paused)
            assertIs<ServerMessage.State>(tvEvents.next())
            assertIs<ServerMessage.State>(browserEvents.next())
            send(EventType.Ended)
            assertIs<ServerMessage.Stop>(tvEvents.next())
            assertIs<ServerMessage.State>(tvEvents.next())
            assertNull(assertIs<ServerMessage.State>(browserEvents.next()).snapshot.party!!.current)
            send(EventType.Ended)
            assertEquals("stale_item", assertIs<ServerMessage.Error>(tvEvents.next()).error)
            browser.sendText(wire.encodeToString(event(current, EventType.Ended)), true).join()
            assertEquals("closed:1008", browserEvents.read())
        } finally {
            tv.abort()
            browser?.abort()
        }
    }
}
