package ru.kheynov.vrubay.application

import ru.kheynov.vrubay.domain.*
import ru.kheynov.vrubay.protocol.*

internal data class PlaybackUi(
    val party: Party? = null,
    val load: ServerMessage.Load? = null,
    val view: PlayerView = PlayerView(),
    val fullscreen: Boolean = false,
    val captions: CaptionState? = null,
    val last: Item? = null,
    val notice: String = "",
) {
    val item get() = party?.current?.takeIf { it.attemptId == load?.playback?.attemptId }?.item ?: load?.playback?.item
}

/** One instance per socket session. No Android objects; callbacks leave through the two ports. */
internal class PlaybackCoordinator(
    private val player: VideoPlayer,
    private val gateway: TvGateway,
    private val added: (Item) -> Unit,
) {
    var state = PlaybackUi()
        private set
    private var lastProgress = 0L
    private val seeks = SeekTracker()
    private var wanted = false
    private var retries = 0
    private var retryAt: Long? = null
    private var loadingSince: Long? = null

    fun message(event: ServerMessage, now: Long) {
        when (event) {
            is ServerMessage.State -> {
                val previous = state.party
                val next = event.snapshot.party
                if (state.fullscreen) next?.newestAddition(previous)?.let(added)
                val sameHistory = previous?.id == next?.id && previous?.startedAt == next?.startedAt
                state = state.copy(party = next, captions = event.snapshot.captions, last = state.last.takeIf { sameHistory },
                    fullscreen = state.fullscreen && next?.current != null, notice = "")
            }
            is ServerMessage.Load -> {
                val p = event.playback
                wanted = p.desired == Desired.PLAY
                seeks.clear()
                retries = 0
                retryAt = null
                loadingSince = if (wanted) now else null
                lastProgress = 0L
                state = state.copy(load = event, captions = null, view = PlayerView(PlayerPhase.LOADING, p.positionMs, p.durationMs ?: 0L))
                gateway.reportDisplay(event, state.fullscreen)
                player.load(p)
            }
            is ServerMessage.Command -> {
                if (state.load?.matches(event) != true) return
                val command = event.command
                when (command.action) {
                    Control.FULLSCREEN -> display(true)
                    Control.SHOW_QUEUE -> display(false)
                    Control.CAPTIONS_ON, Control.CAPTIONS_OFF -> player.command(command)
                    Control.SEEK -> if (state.item?.isLive == false) {
                        seeks.begin(command, now)
                        player.command(command)
                    }
                    Control.PLAY, Control.PAUSE -> {
                        wanted = command.action == Control.PLAY
                        retryAt = null
                        retries = 0
                        loadingSince = if (wanted) now else null
                        player.command(command)
                    }
                    Control.SKIP -> Unit // The server sends a new Load or Stop.
                }
            }
            is ServerMessage.Stop -> if (state.load?.partyId == event.partyId) stop()
            is ServerMessage.Error -> state = state.copy(notice = "Команда устарела")
            else -> Unit
        }
    }

    fun display(expand: Boolean) {
        val load = state.load ?: return
        if (expand == state.fullscreen || (expand && state.view.needsControls)) return
        state = state.copy(fullscreen = expand)
        gateway.reportDisplay(load, expand)
    }

    // A stalled WebView may never deliver another snapshot.
    fun tick(now: Long) {
        val load = state.load ?: return
        val id = seeks.expire(now) ?: return
        val p = load.playback
        gateway.report(TvEvent(EventType.SeekFailed, load.partyId, p.item.id, p.attemptId, commandId = id))
    }

    fun receive(snapshot: PlayerSnapshot, now: Long) {
        val load = state.load ?: return
        val p = load.playback
        if (snapshot.attemptId != p.attemptId) return
        val old = state.view
        val mode = snapshot.events.lastOrNull { it.type == EventType.Live || it.type == EventType.OnDemand }
        val live = mode?.let { it.type == EventType.Live } ?: p.item.isLive
        val playback = if (live == p.item.isLive) p else p.copy(item = p.item.copy(isLive = live))
        if (live) seeks.clear()
        if (playback !== p) state = state.copy(load = load.copy(playback = playback))
        val duration = snapshot.view.duration.takeIf { it in 1..MAX_POSITION_MS } ?: old.duration
        val view = snapshot.view.copy(duration = if (live) 0L else duration)
        fun report(type: EventType, ms: Long, id: String? = null) {
            gateway.report(TvEvent(type, load.partyId, p.item.id, p.attemptId,
                ms.coerceIn(0, MAX_POSITION_MS), view.duration.takeIf { it > 0 }, id))
        }
        seeks.observe(snapshot, now)?.let { (id, type) -> report(type, view.position, id) }
        snapshot.events.forEach {
            when (it.type) {
                EventType.Started -> wanted = true
                EventType.Paused, EventType.AutoplayBlocked, EventType.Ended, EventType.Failed -> wanted = false
                else -> Unit
            }
            report(it.type, it.position)
        }
        state = state.copy(view = view, last = if (view.state == PlayerPhase.PLAYING) state.item else state.last)
        if (view.needsControls) display(false)
        if (!live && view.shouldReport(old, now - lastProgress)) {
            report(EventType.Position, view.position)
            lastProgress = now
        }
        recover(snapshot.online, now, playback)
    }

    private fun recover(online: Boolean, now: Long, playback: Playback) {
        val view = state.view
        if (view.state == PlayerPhase.PLAYING) retries = 0
        if (!wanted || view.state !in setOf(PlayerPhase.LOADING, PlayerPhase.BUFFERING, PlayerPhase.HELD)) {
            loadingSince = null
            retryAt = null
            return
        }
        if (!online) {
            retryAt = null
            loadingSince = null
            return
        }
        if (view.state != PlayerPhase.HELD && retryAt == null) {
            val since = loadingSince ?: now.also { loadingSince = it }
            if (now - since < 25000) return
            val load = checkNotNull(state.load)
            gateway.report(TvEvent(EventType.PlayerError, load.partyId, playback.item.id, playback.attemptId, view.position))
            // A timed-out iframe must not be able to resume later on its own.
            player.hold()
            state = state.copy(view = view.copy(state = PlayerPhase.HELD, note = "Нет ответа плеера"))
            display(false)
        }
        if (retries >= 3) {
            state = state.copy(view = state.view.copy(note = "Нажмите «Повторить»"))
            return
        }
        if (retryAt == null) retryAt = now + (3000L shl retries)
        retryIfDue(now)
    }

    private fun retryIfDue(now: Long) {
        val playback = state.load?.playback ?: return
        val at = retryAt ?: return
        if (!wanted || now < at) return
        retries++
        retryAt = null
        loadingSince = now
        state = state.copy(view = state.view.copy(state = PlayerPhase.LOADING, note = ""))
        player.load(playback.copy(positionMs = state.view.position, desired = Desired.PLAY))
    }

    private fun stop() {
        player.stop()
        seeks.clear()
        retryAt = null
        state = PlaybackUi(party = state.party, last = state.last)
    }
}
