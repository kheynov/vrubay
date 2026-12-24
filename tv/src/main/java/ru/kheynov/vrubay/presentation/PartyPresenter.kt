package ru.kheynov.vrubay.presentation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ru.kheynov.vrubay.application.TvConnection
import ru.kheynov.vrubay.application.TvGateway
import ru.kheynov.vrubay.domain.*
import ru.kheynov.vrubay.protocol.*
import kotlinx.coroutines.*
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.util.UUID

internal class PartyPresenter(
    private val scope: CoroutineScope,
    private val client: TvGateway,
    private val player: VideoPlayer,
    private val notifyAdded: (Item) -> Unit,
    private val onPlayback: (Item?, PlayerView) -> Unit,
) {
    private var connection: Job? = null
    private val stream = TvConnection(client)
    var attempt: ServerMessage.Load? = null
        private set
    private var lastProgress = 0L
    var fullscreen by mutableStateOf(false)
        private set
    var lastPlayed by mutableStateOf<Item?>(null)
        private set
    var model by mutableStateOf(PlayerView())
        private set
    var party by mutableStateOf<Party?>(null)
        private set
    var online by mutableStateOf(false)
        private set
    var status by mutableStateOf("Соединяемся с сервером…")
        private set

    fun permissionDenied() {
        status = "Разрешите доступ к локальной сети в настройках «Врубая»"
    }

    fun disconnect() {
        connection?.cancel()
        connection = null
        online = false
        status = "Соединяемся с сервером…"
        stopPlayer()
    }

    fun connect() {
        if (connection?.isActive == true) return
        connection = scope.launch {
            stream.collect(::message) { reason ->
                status = reason
                online = false
                stopPlayer()
            }
        }
    }

    private fun message(event: ServerMessage) {
        when (event) {
            is ServerMessage.State -> {
                if (event.snapshot.version != PROTOCOL_VERSION) throw SerializationException("version")
                val previous = party
                val next = event.snapshot.party
                if (previous?.id != next?.id) lastPlayed = null
                if (online && fullscreen) next?.newestAddition(previous)?.let(notifyAdded)
                party = next
                if (next?.current == null) fullscreen = false
                updateSession()
                online = true
                status = ""
            }
            is ServerMessage.Load -> {
                val p = event.playback
                attempt = event
                client.reportDisplay(event, fullscreen)
                lastProgress = 0L
                model = PlayerView("loading", p.positionMs, p.durationMs ?: 0L)
                player.load(p)
                updateSession()
            }
            is ServerMessage.Command -> {
                val load = attempt ?: return
                val cmd = event.command
                if (!load.matches(event)) return
                when (cmd.action) {
                    Control.FULLSCREEN -> changeDisplay(true)
                    Control.SHOW_QUEUE -> changeDisplay(false)
                    else -> player.command(cmd)
                }
            }
            is ServerMessage.Stop -> if (attempt?.partyId == event.partyId) stopPlayer()
            is ServerMessage.Finished -> party = null
            is ServerMessage.Error -> status = "Команда устарела"
            else -> Unit
        }
    }

    fun changeDisplay(expand: Boolean) {
        val load = attempt ?: return
        if (expand == fullscreen || (expand && model.needsControls)) return
        fullscreen = expand
        client.reportDisplay(load, expand)
    }

    fun control(action: Control, ms: Long = 0) {
        if (!online) return
        val load = attempt
        val start = party == null && action == Control.PLAY
        if (!start && load == null) return
        val value = if (action == Control.SEEK) model.seekTarget(ms) else null
        scope.launch {
            try {
                if (start) client.open()
                else if (load != null) client.control(load.partyId, Transport(
                    UUID.randomUUID().toString(), load.playback.item.id, load.playback.attemptId, action, value,
                ))
            } catch (_: IOException) {
                status = "Команда не выполнена"
            }
        }
    }

    fun receive(load: ServerMessage.Load, snapshot: PlayerSnapshot, now: Long) {
        val p = load.playback
        if (attempt !== load || snapshot.attemptId != p.attemptId) return
        val old = model
        val duration = snapshot.view.duration.takeIf { it in 1..MAX_POSITION_MS } ?: old.duration
        fun report(type: EventType, ms: Long) {
            client.report(TvEvent(type, load.partyId, p.item.id, p.attemptId,
                ms.coerceIn(0, MAX_POSITION_MS), duration.takeIf { it > 0 }))
        }
        snapshot.events.forEach { report(it.type, it.position) }
        model = snapshot.view.copy(duration = duration)
        if (model.state == "playing") lastPlayed = party?.current?.item ?: p.item
        if (fullscreen && model.needsControls) changeDisplay(false)
        if (model.shouldReport(old, now - lastProgress)) {
            report(EventType.Position, model.position)
            lastProgress = now
        }
        updateSession()
    }

    private fun stopPlayer() {
        attempt = null
        fullscreen = false
        player.stop()
        model = PlayerView()
        updateSession()
    }

    private fun updateSession() {
        val item = party?.current?.takeIf { it.attemptId == attempt?.playback?.attemptId }?.item
            ?: attempt?.playback?.item
        onPlayback(item, model)
    }
}
