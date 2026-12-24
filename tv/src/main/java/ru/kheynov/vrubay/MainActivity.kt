package ru.kheynov.vrubay

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ru.kheynov.vrubay.data.ServerSettings
import ru.kheynov.vrubay.platform.PlaybackSession
import ru.kheynov.vrubay.platform.WebPlayer
import ru.kheynov.vrubay.presentation.*
import ru.kheynov.vrubay.ui.PartyScreen
import ru.kheynov.vrubay.ui.ServerScreen
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private lateinit var player: WebPlayer
    private lateinit var media: PlaybackSession
    private val vm by viewModels<PartyViewModel> {
        val settings = ServerSettings(applicationContext)
        viewModelFactory { initializer { PartyViewModel(settings) } }
    }
    private var foreground = false

    private val requestLocalNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        connect()
    }

    private fun hasLocalNetworkAccess() =
        Build.VERSION.SDK_INT < 37 ||
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = WebPlayer(this, ::connect)
        media = PlaybackSession(this) { action, ms -> vm.accept(Intent.Press(action, ms)) }
        // Keep the WebView surface outside Compose to avoid black video on some devices.
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent) = handleRemote(event) || super.dispatchKeyEvent(event)
        }
        val chrome = ComposeView(this)
        root.addView(chrome)
        // Keep one full-resolution video surface. Resizing the iframe on every frame
        // would force repeated WebView layouts and can cause black flashes.
        root.addView(player.view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        chrome.setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            val playback = state.playback
            val origin = state.origin
            LaunchedEffect(state.screen) {
                if (state.screen != Screen.ACTIVE) player.view.visibility = View.INVISIBLE
            }
            if (origin != null && state.screen in setOf(Screen.ACTIVE, Screen.WAITING)) {
                PartyScreen(origin, { vm.accept(Intent.ChangeServer) }, playback.party, playback.view,
                    state.connected, playback.notice, playback.last, playback.fullscreen, playback.captions,
                    { vm.accept(Intent.Display(it)) }, { control, ms -> vm.accept(Intent.Press(control, ms)) }) { frame ->
                    player.view.scaleX = frame.scale
                    player.view.scaleY = frame.scale
                    player.view.translationX = frame.dx
                    player.view.translationY = frame.dy
                    if (foreground && state.screen == Screen.ACTIVE) player.view.visibility = View.VISIBLE
                }
            } else ServerScreen(state, vm::accept)
        }
        setContentView(root)
        if (savedInstanceState == null && !hasLocalNetworkAccess()) {
            requestLocalNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.effects.collect(::perform) }
                launch {
                    vm.state.collect { state ->
                        val current = state.playback
                        player.view.keepScreenOn = current.view.playing
                        media.update(current.item, current.view)
                    }
                }
                launch {
                    while (isActive) {
                        val state = vm.state.value
                        if (foreground && state.playback.load != null) {
                            vm.accept(Intent.Tick(state.generation))
                            player.snapshot { vm.accept(Intent.Sample(state.generation, it)) }
                        }
                        delay(400)
                    }
                }
            }
        }
    }

    private fun perform(effect: Effect) {
        when (effect) {
            is Effect.Command -> player.command(effect.command)
            is Effect.Load -> player.load(effect.playback)
            Effect.Stop -> player.stop()
            Effect.Hold -> player.hold()
            Effect.AskPermission -> if (Build.VERSION.SDK_INT >= 37) {
                requestLocalNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
            is Effect.Toast -> Toast.makeText(this, effect.text, Toast.LENGTH_SHORT).show()
            is Effect.Added -> with(effect.item) {
                Toast.makeText(this@MainActivity, "${author.emoji}  ${author.name} · В очереди: ${title ?: videoId}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun connect() {
        if (foreground && player.loaded) vm.accept(Intent.Resume(hasLocalNetworkAccess()))
    }

    private fun handleRemote(event: KeyEvent): Boolean {
        val state = vm.state.value
        if (state.screen != Screen.ACTIVE) return false
        if (state.playback.fullscreen && event.keyCode in listOf(
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MENU,
            )) {
            if (event.action == KeyEvent.ACTION_UP) vm.accept(Intent.Display(false))
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU && state.playback.load != null) {
            if (event.action == KeyEvent.ACTION_UP) vm.accept(Intent.Display(true))
            return true
        }
        return false
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        player.view.onResume()
        media.session.isActive = true
        connect()
    }

    override fun onPause() {
        foreground = false
        vm.accept(Intent.Suspend)
        player.stop()
        media.session.isActive = false
        player.view.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        media.session.release()
        player.view.destroy()
        super.onDestroy()
    }
}
