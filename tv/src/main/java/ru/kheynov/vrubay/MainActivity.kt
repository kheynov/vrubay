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
import ru.kheynov.vrubay.data.deviceToken
import ru.kheynov.vrubay.data.TvClient
import ru.kheynov.vrubay.platform.PlaybackSession
import ru.kheynov.vrubay.platform.WebPlayer
import ru.kheynov.vrubay.presentation.PartyPresenter
import ru.kheynov.vrubay.ui.PartyScreen
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private lateinit var player: WebPlayer
    private lateinit var media: PlaybackSession
    private lateinit var presenter: PartyPresenter
    private var foreground = false

    private val requestLocalNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        connect()
    }

    private fun hasLocalNetworkAccess() =
        Build.VERSION.SDK_INT < 37 ||
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val origin = BuildConfig.PARTY_URL
        player = WebPlayer(this, ::connect)
        media = PlaybackSession(this) { action, ms -> presenter.control(action, ms) }
        presenter = PartyPresenter(lifecycleScope, TvClient(origin, deviceToken(origin)), player,
            notifyAdded = {
                Toast.makeText(this, "${it.author.emoji}  ${it.author.name} · В очереди: ${it.title ?: it.videoId}",
                    Toast.LENGTH_SHORT).show()
            },
            onPlayback = { item, model ->
                player.view.keepScreenOn = model.playing
                media.update(item, model)
            },
        )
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
            PartyScreen(presenter.party, presenter.model, presenter.online, presenter.status,
                presenter.lastPlayed, presenter.fullscreen, presenter::changeDisplay, presenter::control) { frame ->
                player.view.scaleX = frame.scale
                player.view.scaleY = frame.scale
                player.view.translationX = frame.dx
                player.view.translationY = frame.dy
                if (foreground && presenter.online) player.view.visibility = View.VISIBLE
            }
        }
        setContentView(root)
        if (savedInstanceState == null && !hasLocalNetworkAccess()) {
            requestLocalNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
        lifecycleScope.launch {
            while (isActive) {
                val load = presenter.attempt
                if (foreground && load != null) {
                    player.snapshot { presenter.receive(load, it, SystemClock.elapsedRealtime()) }
                }
                delay(400)
            }
        }
    }

    private fun connect() {
        if (!foreground) return
        if (!hasLocalNetworkAccess()) presenter.permissionDenied()
        else if (player.loaded) presenter.connect()
    }

    private fun handleRemote(event: KeyEvent): Boolean {
        if (presenter.fullscreen && event.keyCode in listOf(
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MENU,
            )) {
            if (event.action == KeyEvent.ACTION_UP) presenter.changeDisplay(false)
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU && presenter.attempt != null) {
            if (event.action == KeyEvent.ACTION_UP) presenter.changeDisplay(true)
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
        presenter.disconnect()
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
