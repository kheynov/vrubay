package ru.kheynov.vrubay.presentation

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import ru.kheynov.vrubay.application.*
import ru.kheynov.vrubay.domain.*
import ru.kheynov.vrubay.protocol.*
import java.io.IOException
import java.util.UUID

internal enum class Screen { INITIALIZING, SETUP, CONNECTING, WAITING, ACTIVE, ERROR }

internal data class Editor(val text: String, val checking: Boolean = false, val error: String? = null)
internal data class UiState(
    val origin: String? = null,
    val saved: String? = null,
    val editor: Editor? = null,
    val connected: Boolean = false,
    val initialized: Boolean = false,
    val error: String? = null,
    val permissionDenied: Boolean = false,
    val playback: PlaybackUi = PlaybackUi(),
    val generation: Long = 0,
) {
    val screen get() = when {
        !initialized -> Screen.INITIALIZING
        editor != null -> Screen.SETUP
        error != null -> Screen.ERROR
        !connected -> Screen.CONNECTING
        playback.party?.current != null -> Screen.ACTIVE
        else -> Screen.WAITING
    }
}

internal sealed interface Intent {
    data class Resume(val permitted: Boolean) : Intent
    data object Suspend : Intent
    data object ChangeServer : Intent
    data class Edit(val value: String) : Intent
    data object Submit : Intent
    data object Cancel : Intent
    data object Retry : Intent
    data object ReturnToSaved : Intent
    data class Display(val expand: Boolean) : Intent
    data class Press(val action: Control, val ms: Long = 0) : Intent
    data class Tick(val generation: Long) : Intent
    data class Sample(val generation: Long, val snapshot: PlayerSnapshot) : Intent
}

internal sealed interface Effect {
    data class Load(val playback: Playback) : Effect
    data class Command(val command: Transport) : Effect
    data object Stop : Effect
    data object Hold : Effect
    data class Added(val item: Item) : Effect
    data class Toast(val text: String) : Effect
    data object AskPermission : Effect
}

private sealed interface Incoming {
    data class Checked(val ticket: Long, val address: ServerAddress, val error: Throwable?) : Incoming
    data class Message(val generation: Long, val value: ServerMessage) : Incoming
    data class Lost(val generation: Long, val cause: Throwable) : Incoming
    data class Retry(val generation: Long) : Incoming
    data class Failed(val generation: Long) : Incoming
    data class User(val intent: Intent) : Incoming
}

/** Single consumer; a probe never owns or changes the live player's session. */
internal class PartyStore(
    private val scope: CoroutineScope,
    private val settings: Settings,
    private val probe: suspend (ServerAddress) -> Unit,
    private val gateway: (ServerAddress, String) -> TvGateway,
    private val time: () -> Long,
) {
    private val inbox = Channel<Incoming>(Channel.UNLIMITED)
    private val output = Channel<Effect>(Channel.UNLIMITED)
    val effects = output.receiveAsFlow()
    private val mutable = MutableStateFlow(UiState())
    val state = mutable.asStateFlow()
    private var ui: UiState
        get() = mutable.value
        set(value) { mutable.value = value }
    private var foreground = false
    private var checking: Job? = null
    private var ticket = 0L
    private var connection: Job? = null
    private var client: TvGateway? = null
    private var playback: PlaybackCoordinator? = null
    private var backoff = 1000L
    private var opened: String? = null
    private val player = object : VideoPlayer {
        override fun load(playback: Playback) { output.trySend(Effect.Load(playback)) }
        override fun command(command: Transport) { output.trySend(Effect.Command(command)) }
        override fun stop() { output.trySend(Effect.Stop) }
        override fun hold() { output.trySend(Effect.Hold) }
    }

    init {
        scope.launch {
            val saved = try { settings.last() } catch (_: IOException) { null }
            ui = UiState(origin = saved, saved = saved, initialized = true, editor = if (saved == null) Editor("") else null)
            for (event in inbox) reduce(event)
        }
    }

    fun accept(intent: Intent) { inbox.trySend(Incoming.User(intent)) }

    private suspend fun reduce(event: Incoming) {
        when (event) {
            is Incoming.User -> handle(event.intent)
            is Incoming.Checked -> if (event.ticket == ticket && foreground) {
                val error = event.error
                if (error == null) switch(event.address)
                else if (ui.editor != null) ui = ui.copy(editor = ui.editor?.copy(checking = false, error = connectionError(error)))
                else lost(error)
            }
            is Incoming.Lost -> if (event.generation == ui.generation) lost(event.cause)
            is Incoming.Retry -> if (event.generation == ui.generation && foreground && ui.editor == null) check(ui.origin)
            is Incoming.Failed -> if (event.generation == ui.generation) output.trySend(Effect.Toast("Команда не выполнена"))
            is Incoming.Message -> if (event.generation == ui.generation) {
                val message = event.value
                if (message is ServerMessage.State) {
                    if (message.snapshot.version != PROTOCOL_VERSION) return lost(HttpFailure(426))
                    if (!ui.connected) {
                        val origin = checkNotNull(ui.origin)
                        try {
                            if (origin != ui.saved) settings.save(origin)
                        } catch (e: IOException) { return lost(e) }
                        opened = origin
                        backoff = 1000L
                        ui = ui.copy(connected = true, saved = origin, error = null)
                    }
                }
                playback?.message(message, time())
            }
        }
        playback?.let { ui = ui.copy(playback = it.state) }
    }

    private suspend fun handle(intent: Intent) {
        when (intent) {
            is Intent.Resume -> {
                foreground = true
                ui = ui.copy(permissionDenied = !intent.permitted)
                if (!intent.permitted) {
                    disconnect()
                    ui = ui.copy(error = connectionError(SecurityException()), editor = null)
                } else if (ui.editor == null && !ui.connected && connection == null) {
                    if (ui.origin == null) ui = ui.copy(editor = Editor(""), error = null)
                    else check(ui.origin)
                }
            }
            Intent.Suspend -> {
                foreground = false
                invalidateProbe()
                ui = ui.copy(editor = ui.editor?.copy(checking = false))
                disconnect()
            }
            Intent.ChangeServer -> {
                invalidateProbe()
                playback?.display(false)
                ui = ui.copy(editor = Editor(ui.origin.orEmpty()))
            }
            Intent.Cancel -> {
                invalidateProbe()
                if (ui.origin != null) {
                    ui = ui.copy(editor = null)
                    if (!ui.connected && connection == null && !ui.permissionDenied) check(ui.origin)
                } else ui = ui.copy(editor = ui.editor?.copy(checking = false))
            }
            Intent.ReturnToSaved -> check(ui.saved)
            is Intent.Edit -> if (ui.editor?.checking == false) ui = ui.copy(editor = Editor(intent.value.take(512)))
            Intent.Submit -> check(ui.editor?.text)
            Intent.Retry -> if (ui.permissionDenied) output.trySend(Effect.AskPermission) else check(ui.origin)
            is Intent.Display -> playback?.display(intent.expand)
            is Intent.Press -> send(intent)
            is Intent.Tick -> if (intent.generation == ui.generation) playback?.tick(time())
            is Intent.Sample -> if (intent.generation == ui.generation) playback?.receive(intent.snapshot, time())
        }
    }

    private fun invalidateProbe() {
        checking?.cancel()
        checking = null
        ticket++
    }

    private fun check(text: String?) {
        if (!foreground || text == null) return
        if (ui.permissionDenied) {
            output.trySend(Effect.AskPermission)
            return
        }
        invalidateProbe()
        val address = try { ServerAddress.parse(text) } catch (_: IllegalArgumentException) {
            ui = ui.copy(editor = Editor(text, error = "Введите локальный IP:порт или адрес https:// без пути"))
            return
        }
        val id = ticket
        ui = ui.copy(editor = ui.editor?.copy(checking = true, error = null), error = null)
        checking = scope.launch {
            val error = try { probe(address); null } catch (e: Exception) {
                if (e is CancellationException) throw e
                e
            }
            inbox.send(Incoming.Checked(id, address, error))
        }
    }

    private suspend fun disconnect() {
        connection?.cancelAndJoin()
        connection = null
        client = null
        playback = null
        player.stop()
        ui = ui.copy(generation = ui.generation + 1, connected = false, playback = PlaybackUi())
    }

    private suspend fun switch(address: ServerAddress) {
        if (ui.connected && ui.origin == address.origin) {
            ui = ui.copy(editor = null)
            return
        }
        disconnect()
        ui = ui.copy(origin = address.origin, editor = null, error = null)
        val generation = ui.generation
        val token = try { settings.token(address.origin) } catch (e: IOException) { return lost(e) }
        val next = gateway(address, token)
        client = next
        playback = PlaybackCoordinator(player, next) { output.trySend(Effect.Added(it)) }
        val open = opened != address.origin
        connection = scope.launch {
            try {
                next.register()
                if (open) next.open()
                next.messages().collect { inbox.send(Incoming.Message(generation, it)) }
                throw IOException("Socket closed")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                inbox.send(Incoming.Lost(generation, e))
            }
        }
    }

    private suspend fun lost(cause: Throwable) {
        disconnect()
        ui = ui.copy(error = connectionError(cause))
        if (ui.editor == null && cause is IOException && cause !is HttpFailure && cause !is javax.net.ssl.SSLException) {
            val generation = ui.generation
            val wait = backoff
            backoff = (wait * 2).coerceAtMost(15000)
            checking = scope.launch { delay(wait); inbox.send(Incoming.Retry(generation)) }
        }
    }

    private fun send(press: Intent.Press) {
        val session = client ?: return
        val parent = connection ?: return
        if (!ui.connected || ui.editor != null) return
        val state = ui.playback
        val load = state.load
        val start = state.party == null && press.action == Control.PLAY
        val generation = ui.generation
        if (press.action == Control.SEEK && state.item?.isLive != false) return
        CoroutineScope(scope.coroutineContext + parent).launch {
            try {
                if (start) session.open()
                else if (load != null) session.control(load.partyId, Transport(
                    UUID.randomUUID().toString(), load.playback.item.id, load.playback.attemptId, press.action,
                    if (press.action == Control.SEEK) state.view.seekTarget(press.ms) else null,
                ))
            } catch (_: IOException) { inbox.send(Incoming.Failed(generation)) }
        }
    }
}
