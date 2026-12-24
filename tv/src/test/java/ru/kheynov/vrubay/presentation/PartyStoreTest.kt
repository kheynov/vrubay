@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ru.kheynov.vrubay.presentation

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import ru.kheynov.vrubay.application.*
import ru.kheynov.vrubay.domain.*
import ru.kheynov.vrubay.protocol.*
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.*

private const val HOME = "https://music.example.com"
private const val LAN = "http://192.168.1.50:9123"
private val load = ServerMessage.Load("party", Playback(Item("order", "abcdefghijk", Profile("id", "Guest", "G"), 0), "same-id"))
private val snapshot = ServerMessage.State(Snapshot(Party("party", 0, current = load.playback), true))

private class Preferences(var saved: String? = null) : Settings {
    val tokens = mutableMapOf<String, String>()
    override suspend fun last() = saved
    override suspend fun save(origin: String) { saved = origin }
    override suspend fun token(origin: String) = tokens.getOrPut(origin) { "secret-" + tokens.size }
}

private class FakeGateway : TvGateway {
    val frames = Channel<ServerMessage>(Channel.UNLIMITED)
    val controls = mutableListOf<Transport>()
    val reports = mutableListOf<TvEvent>()
    var cancelled = false
    var busy = false
    override suspend fun register() { if (busy) throw HttpFailure(409) }
    override fun messages() = frames.receiveAsFlow().onCompletion { cancelled = true }
    override fun reportDisplay(load: ServerMessage.Load, fullscreen: Boolean) = Unit
    override fun report(event: TvEvent) { reports.add(event) }
    override suspend fun control(partyId: String, command: Transport) { controls.add(command) }
    fun ready() {
        frames.trySend(snapshot)
        frames.trySend(load)
    }
}

private class FakePlayer : VideoPlayer {
    val loads = mutableListOf<Playback>()
    var holds = 0
    override fun hold() { holds++ }
    override fun load(playback: Playback) { loads.add(playback) }
    val commands = mutableListOf<Transport>()
    override fun command(command: Transport) { commands.add(command) }
    override fun stop() = Unit
}

class PartyStoreTest {
    @Test fun firstSetupSwitchCancelRestartAndLateSamples() = runTest {
        val prefs = Preferences()
        val sessions = mutableListOf<FakeGateway>()
        val probes = mutableListOf<String>()
        val delayLan = CompletableDeferred<Unit>()
        fun store() = PartyStore(backgroundScope, prefs, { address ->
            probes.add(address.origin)
            if (address.origin == LAN) delayLan.await()
            if (address.origin.contains("bad")) throw SSLHandshakeException("bad")
        }, { address, token ->
            assertEquals(address.origin, probes.last())
            assertEquals(prefs.tokens[address.origin], token)
            FakeGateway().also(sessions::add)
        }, { currentTime })
        var vm = store()
        fun send(vararg events: Intent) {
            events.forEach(vm::accept)
            runCurrent()
        }
        send(Intent.Resume(true))
        assertEquals(Screen.SETUP, vm.state.value.screen)
        send(Intent.Edit("8.8.8.8:8080"), Intent.Submit)
        assertTrue(probes.isEmpty())
        send(Intent.Edit(HOME + "/"), Intent.Submit)
        val home = sessions.single()
        assertNull(prefs.saved)
        home.ready()
        runCurrent()
        val first = vm.state.value.generation
        assertEquals(HOME, prefs.saved)
        assertEquals(Screen.ACTIVE, vm.state.value.screen)
        send(Intent.ChangeServer, Intent.Edit("https://bad.example"), Intent.Submit)
        assertContains(vm.state.value.editor!!.error!!, "HTTPS")
        assertEquals(setOf(HOME), prefs.tokens.keys)
        assertFalse(home.cancelled)
        send(Intent.Cancel)
        assertEquals(Screen.ACTIVE, vm.state.value.screen)
        send(Intent.ChangeServer, Intent.Edit("192.168.1.50:9123"), Intent.Submit)
        assertFalse(home.cancelled)
        send(Intent.Cancel)
        delayLan.complete(Unit)
        runCurrent()
        assertEquals(1, sessions.size)
        send(Intent.ChangeServer, Intent.Edit("192.168.1.50:9123"), Intent.Submit)
        assertTrue(home.cancelled)
        assertNull(vm.state.value.playback.load)
        assertEquals(HOME, prefs.saved)
        val lan = sessions.last()
        lan.ready()
        runCurrent()
        assertEquals(LAN, prefs.saved)
        assertNotEquals(prefs.tokens[LAN], prefs.tokens[HOME])
        val stale = PlayerSnapshot("same-id", PlayerView(PlayerPhase.PLAYING), listOf(PlayerEvent(EventType.Ended, 0)))
        send(Intent.Sample(first, stale))
        assertTrue(lan.reports.isEmpty())
        repeat(2) { assertEquals(Screen.ACTIVE, vm.state.first().screen) }
        send(Intent.Press(Control.PAUSE))
        assertEquals(Control.PAUSE, lan.controls.single().action)
        assertTrue(home.controls.isEmpty())
        send(Intent.Suspend)
        assertTrue(lan.cancelled)
        vm = store()
        send(Intent.Resume(true))
        assertEquals(LAN, probes.last())
        sessions.last().ready()
        runCurrent()
        send(Intent.ChangeServer, Intent.Edit(HOME), Intent.Submit)
        sessions.last().ready()
        runCurrent()
        assertEquals(HOME, prefs.saved)
        assertEquals(2, prefs.tokens.size)
    }

    @Test fun permissionBusyAndReconnectPreserveSelection() = runTest {
        val prefs = Preferences(HOME)
        val sessions = mutableListOf<FakeGateway>()
        val store = PartyStore(backgroundScope, prefs, {}, { address, _ ->
            FakeGateway().also {
                it.busy = address.origin == LAN
                sessions.add(it)
            }
        }, { currentTime })
        store.accept(Intent.Resume(false))
        runCurrent()
        assertTrue(store.state.value.permissionDenied)
        assertTrue(sessions.isEmpty())
        store.accept(Intent.Resume(true))
        runCurrent()
        sessions.single().ready()
        runCurrent()
        sessions.single().frames.close(IOException())
        runCurrent()
        assertEquals(Screen.ERROR, store.state.value.screen)
        advanceTimeBy(1001)
        assertEquals(2, sessions.size)
        sessions.last().ready()
        runCurrent()
        store.accept(Intent.ChangeServer)
        store.accept(Intent.Edit(LAN))
        store.accept(Intent.Submit)
        runCurrent()
        assertContains(store.state.value.error!!, "Другой телевизор")
        assertEquals(HOME, prefs.saved)
        store.accept(Intent.ReturnToSaved)
        runCurrent()
        sessions.last().ready()
        runCurrent()
        assertEquals(Screen.ACTIVE, store.state.value.screen)
        assertEquals(HOME, store.state.value.origin)
    }

    @Test fun captionControlsAreScopedToOneAttemptAndNeverChangePlayback() {
        val tv = FakeGateway()
        val player = FakePlayer()
        val coordinator = PlaybackCoordinator(player, tv) {}
        coordinator.message(snapshot, 0)
        coordinator.message(load, 0)
        val off = Transport("a", "order", "same-id", Control.CAPTIONS_OFF)
        coordinator.message(ServerMessage.Command("party", off.copy(attemptId = "old")), 1)
        coordinator.message(ServerMessage.Command("party", off), 2)
        assertEquals(listOf(off), player.commands)
        assertNull(coordinator.state.captions)
        coordinator.receive(PlayerSnapshot("same-id", PlayerView(PlayerPhase.PAUSED),
            listOf(PlayerEvent(EventType.CaptionsOff, 0))), 3)
        assertEquals(EventType.CaptionsOff, tv.reports.single().type)
        coordinator.message(ServerMessage.State(snapshot.snapshot.copy(captions = CaptionState.OFF)), 4)
        assertEquals(CaptionState.OFF, coordinator.state.captions)
        coordinator.message(load.copy(playback = load.playback.copy(attemptId = "new")), 5)
        assertNull(coordinator.state.captions)
    }

    @Test fun playerCorrectsTheUrlHintAndStartsReportingProgressForRecordings() {
        val tv = FakeGateway()
        val coordinator = PlaybackCoordinator(FakePlayer(), tv) {}
        coordinator.message(snapshot, 0)
        coordinator.message(load, 0)
        fun sample(mode: EventType, duration: Long) = PlayerSnapshot("same-id",
            PlayerView(PlayerPhase.PLAYING, 0, duration), listOf(PlayerEvent(mode, 0)))
        coordinator.receive(sample(EventType.Live, 0), 1000)
        assertTrue(coordinator.state.load!!.playback.item.isLive)
        assertEquals(EventType.Live, tv.reports.single().type)
        coordinator.receive(sample(EventType.OnDemand, 60000), 2000)
        assertFalse(coordinator.state.load!!.playback.item.isLive)
        assertEquals(60000, tv.reports.first { it.type == EventType.OnDemand }.durationMs)
        assertEquals(EventType.Position, tv.reports.last().type)
    }

    @Test fun stalledPlayerFailsOnlyTheLatestSeekOnceWithoutAnySamples() {
        val tv = FakeGateway()
        val coordinator = PlaybackCoordinator(FakePlayer(), tv) {}
        coordinator.message(snapshot, 0)
        coordinator.message(load, 0)
        val seek = Transport("a", "order", "same-id", Control.SEEK, 5000)
        coordinator.message(ServerMessage.Command("party", seek), 100)
        coordinator.message(ServerMessage.Command("party", seek.copy(commandId = "b")), 300)
        coordinator.tick(6100)
        assertTrue(tv.reports.isEmpty())
        coordinator.tick(6300)
        coordinator.tick(8000)
        assertEquals(EventType.SeekFailed, tv.reports.single().type)
        assertEquals("b", tv.reports.single().commandId)
    }

    @Test fun retriesAreBoundedAndNeverAdvanceTheQueue() {
        val player = FakePlayer()
        val tv = FakeGateway()
        val coordinator = PlaybackCoordinator(player, tv) {}
        coordinator.message(snapshot, 0)
        coordinator.message(load, 0)
        val wait = PlayerSnapshot("same-id", PlayerView(PlayerPhase.LOADING), emptyList())
        coordinator.receive(wait, 25000)
        assertEquals(1, player.holds)
        assertEquals(EventType.PlayerError, tv.reports.single().type)
        val held = wait.copy(view = PlayerView(PlayerPhase.HELD, 12000))
        coordinator.receive(held, 28000)
        coordinator.receive(held, 28001)
        coordinator.receive(held, 34001)
        coordinator.receive(held, 34002)
        coordinator.receive(held, 46002)
        coordinator.receive(held, 99999)
        assertEquals(4, player.loads.size)
        assertEquals(12000L, player.loads.last().positionMs)
        assertTrue(tv.controls.isEmpty())
        coordinator.message(ServerMessage.Stop(load.partyId), 100000)
        coordinator.receive(held, 110000)
        assertEquals(4, player.loads.size)
    }
}
