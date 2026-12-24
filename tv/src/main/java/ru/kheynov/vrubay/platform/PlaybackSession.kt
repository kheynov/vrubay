package ru.kheynov.vrubay.platform

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import ru.kheynov.vrubay.domain.ClickGuard
import ru.kheynov.vrubay.domain.PlayerView
import ru.kheynov.vrubay.domain.SEEK_STEP_MS
import ru.kheynov.vrubay.protocol.*

internal class PlaybackSession(context: Context, control: (Control, Long) -> Unit) {
    private var lastMetadata: Pair<Item?, Long>? = null
    private var position = 0L
    val session = MediaSession(context, "Vrubay").apply {
        setCallback(object : MediaSession.Callback() {
            private val skips = ClickGuard()

            override fun onPlay() = control(Control.PLAY, 0)
            override fun onPause() = control(Control.PAUSE, 0)
            override fun onSkipToNext() {
                if (skips.accept(SystemClock.elapsedRealtime())) control(Control.SKIP, 0)
            }
            override fun onSeekTo(pos: Long) = control(Control.SEEK, pos)
            override fun onFastForward() = control(Control.SEEK, position + SEEK_STEP_MS)
            override fun onRewind() = control(Control.SEEK, position - SEEK_STEP_MS)
        })
    }

    fun update(item: Item?, model: PlayerView) {
        position = model.position
        val metadata = item to model.duration
        if (metadata != lastMetadata) {
            lastMetadata = metadata
            session.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, item?.title ?: item?.videoId ?: "Врубай")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, item?.author?.name ?: "")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, model.duration).build())
        }
        val state = when (model.state) {
            "playing" -> PlaybackState.STATE_PLAYING
            "buffering", "loading" -> PlaybackState.STATE_BUFFERING
            "idle", "finished" -> PlaybackState.STATE_STOPPED
            else -> PlaybackState.STATE_PAUSED
        }
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD
        session.setPlaybackState(PlaybackState.Builder().setActions(actions)
            .setState(state, model.position, if (state == PlaybackState.STATE_PLAYING) 1f else 0f).build())
    }
}
