package ru.kheynov.vrubay.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import ru.kheynov.vrubay.protocol.Item
import ru.kheynov.vrubay.protocol.Party

@Composable
internal fun Waiting(origin: String, change: () -> Unit, party: Party?, online: Boolean, status: String, last: Item?, open: () -> Unit) {
    val start = remember { FocusRequester() }
    val pulse = rememberInfiniteTransition(label = "Граммпластинка").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(7400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "Свет",
    )
    Box(Modifier.fillMaxSize().background(ink)) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(size.width * (.83f - .09f * pulse.value), size.height * .45f)
            drawCircle(Brush.radialGradient(listOf(Color(0xFF413A73), ink), center, size.height), size.height, center)
            repeat(8) {
                drawCircle(mint.copy(alpha = .09f), size.height * (.36f + it * .064f + .065f * pulse.value),
                    center, style = Stroke(1.5f))
            }
        }
        DigitalClock(Modifier.align(Alignment.TopStart).padding(screenInset))
        Row(Modifier.fillMaxSize().padding(48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Label("В Р У Б А Й    /    ТВ", 18, mint)
                when {
                    !online -> {
                        Label("Подключаемся", 32)
                        Label(status, 17, dim, 2)
                    }
                    party == null -> {
                        Label("Вечеринка завершена", 32, lines = 2)
                        Action("start_party", "Начать вечеринку", Modifier.focusRequester(start), onClick = open)
                    }
                    else -> {
                        Label("Какой клип включим?", 36, lines = 2)
                        Label("Подключитесь к домашнему Wi-Fi и наведите камеру на QR-код.", 18, dim, 3)
                        Label("Вставьте ссылку из YouTube и нажмите «В очередь».", 18, dim, 3)
                        last?.let {
                            Spacer(Modifier.height(6.dp))
                            Label("Только что играло", 13, mint)
                            Label("${it.author.emoji}  ${it.author.name}   ·   ${it.title ?: it.videoId}", 16)
                        }
                    }
                }
                Action("change_server", "Сменить сервер",
                    if (party != null) Modifier.focusRequester(start) else Modifier, onClick = change)
                LaunchedEffect(party?.id) { start.requestFocus() }
            }
            Column(Modifier.fillMaxWidth(.39f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                JoinCode(origin, Modifier.fillMaxWidth().aspectRatio(1f))
                Label(origin, 15)
            }
        }
    }
}
