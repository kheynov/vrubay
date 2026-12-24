package ru.kheynov.vrubay.data

import ru.kheynov.vrubay.application.HttpFailure
import ru.kheynov.vrubay.application.TvGateway
import ru.kheynov.vrubay.protocol.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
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
internal class TvClient(private val address: ServerAddress, private val bearer: String) : TvGateway {
    companion object {
        private val http = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()

        // No cookies, bearer or registration during candidate validation.
        suspend fun probe(address: ServerAddress) {
            val text = execute(HttpRequest.Builder().url(address.origin + "/api/v2/info").build())
            val info = wire.decodeFromString<ServerInfo>(text)
            if (info != ServerInfo("vrubay", PROTOCOL_VERSION)) throw HttpFailure(426)
        }

        private suspend fun execute(request: HttpRequest): String = suspendCancellableCoroutine { result ->
            val call = http.newCall(request)
            result.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val text = response.use {
                            if (!it.isSuccessful) throw HttpFailure(it.code)
                            it.peekBody(16384L).string()
                        }
                        result.resume(text)
                    } catch (e: IOException) { result.resumeWithException(e) }
                }
            })
        }
    }

    private fun request(path: String) = HttpRequest.Builder()
        .url(address.origin + path)
        .header("Authorization", "Bearer $bearer")

    private suspend fun post(path: String, body: String = "{}") {
        val req = request("/api/v2" + path)
            .post(body.toRequestBody("application/json".toMediaType())).build()
        execute(req)
    }

    override suspend fun register() { post("/tv/pair") }
    override suspend fun open() { post("/tv/parties/open") }
    override suspend fun control(partyId: String, command: Transport) {
        post("/parties/$partyId/playback", wire.encodeToString(command))
    }

    @Volatile private var socket: WebSocket? = null

    override fun messages() = callbackFlow<String> {
        val ws = http.newWebSocket(request("/ws?version=$PROTOCOL_VERSION").build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (trySend(text).isFailure) close(IOException("Resync"))
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (code == 1002 && reason == "protocol_version") close(HttpFailure(426)) else close()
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
    }.map { wire.decodeFromString<ServerMessage>(it) }

    override fun reportDisplay(load: ServerMessage.Load, fullscreen: Boolean) {
        val playback = load.playback
        report(TvEvent(if (fullscreen) EventType.Fullscreen else EventType.Windowed,
            load.partyId, playback.item.id, playback.attemptId))
    }

    override fun report(event: TvEvent) {
        val ws = socket ?: return
        if (!ws.send(wire.encodeToString(event))) ws.cancel()
    }
}
