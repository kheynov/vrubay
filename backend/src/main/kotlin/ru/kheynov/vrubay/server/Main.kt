package ru.kheynov.vrubay.server

import ru.kheynov.vrubay.server.application.*
import ru.kheynov.vrubay.protocol.VideoPreview
import ru.kheynov.vrubay.server.data.Database
import ru.kheynov.vrubay.server.data.fetchPreview
import ru.kheynov.vrubay.server.http.Config
import ru.kheynov.vrubay.server.http.api
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.nio.file.Path

fun main(args: Array<String>) {
    val env = System.getenv()
    val db = Database(Path.of(env["VRUBAY_DB"] ?: "data-v2/vrubay.sqlite"))
    val port = (env["VRUBAY_PORT"] ?: "8080").toInt()
    val config = Config(
        env["VRUBAY_ORIGIN"] ?: "http://localhost:$port",
        env["VRUBAY_WEB_ROOT"]?.let { Path.of(it) },
    )
    if (args.contentEquals(arrayOf("pair-owner"))) {
        db.use {
            // The token is printed only to the invoker of this local command, never by HTTP.
            val token = it.issuePairing(System.currentTimeMillis())
            println("${config.origin}/pair#$token")
        }
        return
    }
    require(args.isEmpty()) { "Expected no arguments or pair-owner" }
    val host = env["VRUBAY_BIND"] ?: "127.0.0.1"
    val room = PartyEngine(db)
    embeddedServer(Netty, host = host, port = port) {
        val videos = if (env["VRUBAY_TITLES"] == "off") VideoCatalog { VideoPreview() } else VideoCatalog(::fetchPreview)
        api(config, room, videos)
        launch(Dispatchers.IO) { room.resolveTitles(videos) }
        monitor.subscribe(io.ktor.server.application.ApplicationStopped) { db.close() }
    }.start(wait = true)
}
