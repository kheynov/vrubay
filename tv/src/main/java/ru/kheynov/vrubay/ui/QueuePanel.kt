package ru.kheynov.vrubay.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import ru.kheynov.vrubay.protocol.Item

@Composable
internal fun UpNext(origin: String, change: () -> Unit, queue: List<Item>, expansion: State<Float>, modifier: Modifier = Modifier) {
    // Enter once from the waiting screen. Track changes and queue edits keep this layer alive.
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) { entrance.animateTo(1f, screenMotion) }
    Column(
        modifier.fillMaxWidth(.30f).fillMaxHeight().graphicsLayer {
            val visible = entrance.value * (1f - expansion.value)
            translationX = (size.width + screenInset.toPx()) * (1f - visible)
        }.background(panel, surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Label("Далее  ·  ${queue.size}", 20)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (queue.isEmpty()) item { Label("Добавьте следующий клип", 14, dim) }
            itemsIndexed(queue, key = { _, item -> item.id }) { i, next ->
                Row(Modifier.fillMaxWidth().animateItem(fadeInSpec = tween(380)), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Cover(next.videoId)
                    Column(Modifier.weight(1f)) {
                        Label(next.title ?: next.videoId, 14, if (i == 0) mint else Color.White)
                        val prefix = if (next.isLive) "● LIVE" else "${i + 1}"
                        Label("$prefix   ${next.author.emoji}  ${next.author.name}", 12, if (next.isLive) mint else dim)
                    }
                }
            }
        }
        JoinCode(origin, Modifier.size(112.dp).align(Alignment.CenterHorizontally))
        Box(Modifier.align(Alignment.CenterHorizontally)) { Label("Добавить с телефона", 13, dim) }
        if (expansion.value == 0f) {
            Action("change_server", "Сменить сервер", Modifier.align(Alignment.CenterHorizontally), onClick = change)
        }
    }
}
