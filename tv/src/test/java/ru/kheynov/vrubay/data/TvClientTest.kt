package ru.kheynov.vrubay.data

import ru.kheynov.vrubay.application.HttpFailure
import ru.kheynov.vrubay.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.produceIn
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request as HttpRequest
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class TvClientTest {
    @Test fun missingFeatureHeaderDoesNotDisableSeekingOrLoseCriticalEvents() {
        for (type in EventType.entries) {
            val event = TvEvent(type, "party", "item", "attempt", 6000, 90000)
            val trial = EventFormat.POSITION_ONLY.encode(event)
            assertEquals(if (type == EventType.Position) 90000L else null, trial.durationMs)
            assertFalse(wire.encodeToString(EventFormat.LEGACY.encode(event)).contains("durationMs"))
            assertEquals(event, EventFormat.FULL.encode(event))
        }
    }

    @Test fun phoneAndTvOverRealHttpAndWebSocket() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val origin = "http://127.0.0.1:$port"
        val dir = Files.createTempDirectory("vrubay-tv-test").toFile()
        fun start(vararg args: String) = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path, "-jar",
            System.getProperty("vrubay.jar"), *args,
        ).directory(dir).redirectError(ProcessBuilder.Redirect.INHERIT).apply {
            environment().putAll(mapOf(
                "VRUBAY_TV_TOKEN" to UUID.randomUUID().toString(),
                "VRUBAY_ORIGIN" to origin, "VRUBAY_PORT" to port.toString(),
                "VRUBAY_BIND" to "127.0.0.1", "VRUBAY_TITLES" to "off",
                "VRUBAY_DB" to File(dir, "test.sqlite").path,
            ))
        }.start()

        val process = start()
        val http = OkHttpClient()
        fun post(path: String, body: String, cookie: String? = null, status: Int = 200): String {
            val request = HttpRequest.Builder().url("$origin/api/v1$path")
                .header("Origin", origin)
                .post(body.toRequestBody("application/json".toMediaType()))
            cookie?.let { request.header("Cookie", it) }
            return http.newCall(request.build()).execute().use {
                assertEquals(status, it.code, path)
                it.header("Set-Cookie")?.substringBefore(';').orEmpty()
            }
        }
        try {
            withTimeout(25000) {
                val tv = TvClient(origin, "tv." + "a".repeat(64))
                withTimeout(10000) {
                    while (true) {
                        try {
                            tv.register()
                            break
                        } catch (failure: HttpFailure) {
                            throw failure
                        } catch (_: IOException) {
                            delay(100)
                        }
                    }
                }
                tv.open()
                val guest = post("/sessions/guest", wire.encodeToString(Guest("Саша", "🐱")))
                val ws = tv.messages().produceIn(this)
                suspend fun state() = assertIs<ServerMessage.State>(ws.receive()).snapshot
                val initial = state()
                assertTrue(initial.tvOnline)
                assertNull(initial.party!!.current)
                val id = initial.party!!.id
                val other = TvClient(origin, "tv." + "b".repeat(64))
                assertEquals(409, assertFailsWith<HttpFailure> { other.register() }.status)
                val path = "/parties/$id"
                val request = wire.encodeToString(Request("1", "https://youtu.be/kXYiU_JCYtU"))
                post("$path/requests", request, guest)
                val load = assertIs<ServerMessage.Load>(ws.receive()).playback
                assertEquals("kXYiU_JCYtU", load.item.videoId)
                assertEquals(load, state().party!!.current)
                fun send(type: EventType, ms: Long) =
                    tv.report(TvEvent(type, id, load.item.id, load.attemptId, ms))
                tv.report(TvEvent(EventType.Started, id, load.item.id, load.attemptId, 0, 144000))
                val started = state().party!!.current!!
                assertEquals(PlayerState.PLAYING, started.reported)
                assertEquals(144000L, started.durationMs)
                val pause = Transport("2", load.item.id, load.attemptId, Control.PAUSE)
                post("$path/playback", wire.encodeToString(pause), guest)
                assertEquals(pause, assertIs<ServerMessage.Command>(ws.receive()).command)
                state()
                send(EventType.Paused, 7390)
                val paused = state().party!!.current!!
                assertEquals(7390L, paused.positionMs)
                val display = ServerMessage.Load(id, load)
                tv.reportDisplay(display, false)
                assertEquals(false, state().fullscreen)
                for (expand in listOf(true, false)) {
                    val command = pause.copy(commandId = "screen-$expand",
                        action = if (expand) Control.FULLSCREEN else Control.SHOW_QUEUE)
                    post("$path/playback", wire.encodeToString(command), guest)
                    assertEquals(command, assertIs<ServerMessage.Command>(ws.receive()).command)
                    assertEquals(!expand, state().fullscreen)
                    tv.reportDisplay(display, expand)
                    val acknowledged = state()
                    assertEquals(expand, acknowledged.fullscreen)
                    assertEquals(paused, acknowledged.party!!.current)
                }
                ws.cancel()
                tv.register()
                val again = tv.messages().produceIn(this)
                assertIs<ServerMessage.State>(again.receive())
                val resumed = assertIs<ServerMessage.Load>(again.receive()).playback
                assertEquals(Desired.PAUSE, resumed.desired)
                assertNotEquals(load.attemptId, resumed.attemptId)
                assertEquals(7390L, resumed.positionMs)
                assertEquals(144000L, resumed.durationMs)
                tv.control(id, Transport("3", resumed.item.id, resumed.attemptId, Control.SKIP))
                assertIs<ServerMessage.Stop>(again.receive())
                assertNull(assertIs<ServerMessage.State>(again.receive()).snapshot.party!!.current)
                // A network error must not consume the queue. An unavailable
                // video, on the other hand, must advance it exactly once.
                suspend fun party() = assertIs<ServerMessage.State>(again.receive()).snapshot.party!!
                post("$path/requests", wire.encodeToString(Request("4", "https://youtu.be/eVTXPUF4Oz4")), guest)
                val first = assertIs<ServerMessage.Load>(again.receive()).playback
                assertEquals(first, party().current)
                post("$path/requests", wire.encodeToString(Request("5", "https://youtu.be/kXYiU_JCYtU")), guest)
                val waiting = party().queue.single()

                tv.report(TvEvent(EventType.PlayerError, id, first.item.id, first.attemptId, 1200))
                val blocked = party()
                assertEquals(PlayerState.BLOCKED, blocked.current!!.reported)
                assertEquals(first.item, blocked.current!!.item)
                assertEquals(waiting, blocked.queue.single())

                tv.report(TvEvent(EventType.Failed, id, first.item.id, first.attemptId, 1200))
                val next = assertIs<ServerMessage.Load>(again.receive()).playback
                assertEquals(waiting, next.item)
                assertTrue(party().queue.isEmpty())
                tv.report(TvEvent(EventType.Ended, id, next.item.id, next.attemptId, 145000))
                assertIs<ServerMessage.Stop>(again.receive())
                val idle = party()
                assertNull(idle.current)
                assertNotNull(idle.idleSince)
                again.cancel()
            }
        } finally {
            process.destroy()
            process.waitFor()
            dir.deleteRecursively()
        }
    }
}
