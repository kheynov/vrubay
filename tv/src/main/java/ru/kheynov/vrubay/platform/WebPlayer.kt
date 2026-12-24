package ru.kheynov.vrubay.platform

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.*
import ru.kheynov.vrubay.domain.*
import ru.kheynov.vrubay.protocol.*
import org.json.JSONObject

internal class WebPlayer(context: Context, onReady: () -> Unit) : VideoPlayer {
    var loaded = false
        private set

    @SuppressLint("SetJavaScriptEnabled")
    val view = WebView(context).apply {
        visibility = View.INVISIBLE
        isFocusable = false
        isFocusableInTouchMode = false
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.scheme == "http") WebResourceResponse("text/plain", "utf-8", null) else null

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.isForMainFrame

            override fun onPageFinished(view: WebView, url: String) {
                loaded = true
                onReady()
            }
        }
        fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
        val html = asset("player.html").replace("/* player.js */", asset("player.js"))
        addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                view: View, l: Int, t: Int, r: Int, b: Int,
                oldL: Int, oldT: Int, oldR: Int, oldB: Int,
            ) {
                if (r <= l || b <= t) return
                removeOnLayoutChangeListener(this)
                loadDataWithBaseURL("https://${context.packageName}/", html, "text/html", "UTF-8", null)
            }
        })
    }

    override fun load(playback: Playback) {
        view.evaluateJavascript("window.vrubay.load(" +
            "${JSONObject.quote(playback.attemptId)},${JSONObject.quote(playback.item.videoId)}," +
            "${playback.positionMs},${playback.desired == Desired.PLAY},${playback.item.isLive})", null)
    }

    override fun command(command: Transport) {
        view.evaluateJavascript("window.vrubay.command(" +
            "${JSONObject.quote(command.attemptId)},'${command.action}',${command.positionMs ?: 0},${JSONObject.quote(command.commandId)})", null)
    }

    override fun hold() {
        view.evaluateJavascript("window.vrubay.hold()", null)
    }

    override fun stop() {
        if (loaded) view.evaluateJavascript("window.vrubay.stop()", null)
        view.visibility = View.INVISIBLE
    }

    fun snapshot(receive: (PlayerSnapshot) -> Unit) {
        view.evaluateJavascript("window.vrubay.snapshot()") { result ->
            if (result?.startsWith("{") != true) return@evaluateJavascript
            val data = JSONObject(result)
            val events = data.getJSONArray("events")
            receive(PlayerSnapshot(
                data.optString("key"),
                PlayerView(PlayerPhase.valueOf(data.getString("state").uppercase()), data.getLong("positionMs"),
                    data.optLong("durationMs"), data.getString("note")),
                List(events.length()) { index ->
                    val event = events.getJSONObject(index)
                    PlayerEvent(EventType.valueOf(event.getString("type")), event.getLong("positionMs"))
                },
                data.optString("seekId").takeIf { it.isNotBlank() },
                data.optBoolean("online", true),
            ))
        }
    }
}
