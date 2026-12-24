package ru.kheynov.vrubay.data

import ru.kheynov.vrubay.application.HttpFailure
import ru.kheynov.vrubay.application.TvGateway
import ru.kheynov.vrubay.protocol.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request as HttpRequest
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One authenticated TV, no cookies and no bearer in the WebView, URLs or redirect targets. */
internal class TvClient(private val origin: String, private val bearer: String) : TvGateway {
    companion object {
        private val http = OkHttpClient.Builder()
            .followRedirects(false)
            .pingInterval(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private fun request(path: String) = HttpRequest.Builder()
        .url(origin + path)
        .header("Authorization", "Bearer $bearer")

    @Volatile private var supportsFullscreen = false
    @Volatile private var eventFormat = EventFormat.POSITION_ONLY

    private suspend fun post(path: String, body: String = "{}") = withContext(Dispatchers.IO) {
        val req = request("/api/v1" + path)
            .post(body.toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use {
            if (!it.isSuccessful) throw HttpFailure(it.code)
            if (path == "/tv/pair") {
                val features = it.header("X-Vrubay-Features").orEmpty().split(',').map(String::trim)
                supportsFullscreen = "fullscreen" in features
                eventFormat = if ("duration" in features) EventFormat.FULL else EventFormat.POSITION_ONLY
            }
            it.body!!.string()
        }
    }

    override suspend fun register() { post("/tv/pair") }
    override suspend fun open() { post("/tv/parties/open") }
    override suspend fun control(partyId: String, command: Transport) {
        post("/parties/$partyId/playback", wire.encodeToString(command))
    }

    @Volatile private var socket: WebSocket? = null

    override fun messages() = callbackFlow<String> {
        val ws = http.newWebSocket(request("/ws").build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (trySend(text).isFailure) close(IOException("Resync"))
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                close()
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                close(IOException("Disconnected", t))
            }
        })
        socket = ws
        awaitClose {
            if (socket === ws) socket = null
            ws.cancel()
        }
    }.map { wire.decodeFromString<ServerMessage>(it) }.filterNot { message ->
        if (eventFormat == EventFormat.POSITION_ONLY && message == ServerMessage.Error("invalid_event")) {
            eventFormat = EventFormat.LEGACY
            true
        } else false
    }

    override fun reportDisplay(load: ServerMessage.Load, fullscreen: Boolean) {
        if (!supportsFullscreen) return
        val playback = load.playback
        report(TvEvent(if (fullscreen) EventType.Fullscreen else EventType.Windowed,
            load.partyId, playback.item.id, playback.attemptId))
    }

    override fun report(event: TvEvent) {
        val ws = socket ?: return
        if (!ws.send(wire.encodeToString(eventFormat.encode(event)))) ws.cancel()
    }
}

// Early 0.4 servers support duration but do not advertise it. Until support is
// known, only an expendable position tick may carry the optional field: older
// servers can reject it without losing Started, Paused, Ended or Failed.
internal enum class EventFormat {
    FULL, POSITION_ONLY, LEGACY;

    fun encode(event: TvEvent): TvEvent =
        if (this == FULL || (this == POSITION_ONLY && event.type == EventType.Position)) event
        else event.copy(durationMs = null)
}
