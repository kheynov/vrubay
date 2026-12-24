package ru.kheynov.vrubay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import ru.kheynov.vrubay.protocol.CaptionState
import ru.kheynov.vrubay.protocol.Control
import ru.kheynov.vrubay.protocol.Item
import ru.kheynov.vrubay.protocol.Party
import ru.kheynov.vrubay.domain.PlayerView
import ru.kheynov.vrubay.domain.PlayerPhase
import ru.kheynov.vrubay.domain.SEEK_STEP_MS

@Composable
private fun PlayerSlot(
    modifier: Modifier, expansion: State<Float>, placePlayer: (PlayerTransform) -> Unit,
) {
    var fitted by remember { mutableStateOf<PlayerTransform?>(null) }
    Box(modifier.background(Color.Black, surface).onGloballyPositioned { slot ->
        val screen = slot.findRootCoordinates().size
        val origin = slot.positionInRoot()
        if (screen.width > 0 && screen.height > 0 && slot.size.width > 0 && slot.size.height > 0) {
            fitted = PlayerTransform.fit(screen.width, screen.height, origin.x, origin.y, slot.size.width, slot.size.height)
        }
    })
    // Only this small scope needs recomposition on each animation frame.
    val frame = fitted?.expandedBy(expansion.value) ?: return
    SideEffect { placePlayer(frame) }
}

@Composable
internal fun PartyScreen(
    origin: String, change: () -> Unit, party: Party?, current: PlayerView, online: Boolean, status: String, last: Item?,
    fullscreen: Boolean, captions: CaptionState?, setFullscreen: (Boolean) -> Unit, send: (Control, Long) -> Unit,
    placePlayer: (PlayerTransform) -> Unit,
) {
    val item = party?.current?.item
    if (!online || party == null || item == null) {
        Waiting(origin, change, online, status, last)
        return
    }

    val expansion = animateFloatAsState(
        targetValue = if (fullscreen) 1f else 0f,
        animationSpec = screenMotion,
        label = "Полный экран",
    )
    val first = remember { FocusRequester() }
    val exit = remember { FocusRequester() }
    val hideDetails = if (fullscreen) Modifier.clearAndSetSemantics {} else Modifier
    val playing = current.playing
    val title = when {
        playing -> "Пауза"
        current.state == PlayerPhase.HELD -> "Повторить"
        else -> "Продолжить"
    }
    // Keep measuring the same slot while the controls fade, even on a quick reversal.
    Row(
        Modifier.fillMaxSize().background(ink).padding(screenInset),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Column(
                Modifier.weight(1f).fillMaxWidth().then(hideDetails).graphicsLayer {
                    alpha = (1f - expansion.value * 1.8f).coerceIn(0f, 1f)
                },
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    DigitalClock()
                    if (captions == CaptionState.ON || captions == CaptionState.OFF) {
                        val enabled = captions == CaptionState.ON
                        Action("captions", if (enabled) "CC · Вкл" else "CC · Выкл",
                            description = if (enabled) "Выключить субтитры" else "Включить субтитры") {
                            send(if (enabled) Control.CAPTIONS_OFF else Control.CAPTIONS_ON, 0)
                        }
                    } else if (captions == CaptionState.UNAVAILABLE) {
                        Label("Субтитры недоступны", 13, dim)
                    }
                    if (item.isLive) Label("●  ПРЯМОЙ ЭФИР", 14, mint)
                    else Label("${time(current.position)}  /  ${if (current.duration > 0) time(current.duration) else "–:––"}", 14, dim)
                }
                PlayerSlot(Modifier.weight(1f).fillMaxWidth(), expansion, placePlayer)
                Label(item.title ?: "YouTube · ${item.videoId}", 18)
                Label("${item.author.emoji}  ${item.author.name}    ${status.ifEmpty { current.note }}", 14, dim)
            }
            // Fade only the pixels. A transparent layer also hides its buttons from accessibility.
            Row(
                Modifier.drawWithContent {
                    val cover = (expansion.value * 1.8f).coerceIn(0f, 1f)
                    if (cover < 1f) drawContent()
                    if (cover > 0f) drawRect(ink, alpha = cover)
                },
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Voice activation can pause playback between targeting a button and tapping it.
                // Keep the entire row stable when «Пауза» becomes «Продолжить».
                Action("play_pause", title, Modifier.widthIn(min = 108.dp).focusRequester(first)) {
                    send(if (playing) Control.PAUSE else Control.PLAY, 0)
                }
                if (!item.isLive) {
                    Action("restart", "Сначала") { send(Control.SEEK, 0) }
                    Action("seek_back", "−10 с", description = "Перемотать на 10 секунд назад") {
                        send(Control.SEEK, current.position - SEEK_STEP_MS)
                    }
                    Action("seek_forward", "+10 с", description = "Перемотать на 10 секунд вперёд") {
                        send(Control.SEEK, current.position + SEEK_STEP_MS)
                    }
                }
                Action("skip", "Следующий клип") { send(Control.SKIP, 0) }
                Action(
                    if (fullscreen) "show_queue" else "fullscreen",
                    if (fullscreen) "Показать очередь" else "На полный экран",
                    if (fullscreen) Modifier.focusRequester(exit) else Modifier,
                ) { setFullscreen(!fullscreen) }
            }
        }
        UpNext(origin, change, party.queue, expansion, hideDetails)
    }
    BackHandler(enabled = fullscreen) { setFullscreen(false) }
    LaunchedEffect(fullscreen) {
        if (fullscreen) exit.requestFocus() else first.requestFocus()
    }
}
