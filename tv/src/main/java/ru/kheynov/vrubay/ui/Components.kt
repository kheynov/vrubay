package ru.kheynov.vrubay.ui

import android.os.SystemClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.kheynov.vrubay.domain.ClickGuard

internal val ink = Color(0xFF0C0D17)
internal val panel = Color(0xFF1D2032)
internal val mint = Color(0xFFC6FF6A)
internal val dim = Color(0xFFADB3CA)
internal val surface = RoundedCornerShape(16.dp)
internal val screenInset = 20.dp
internal val screenMotion = tween<Float>(durationMillis = 360, easing = FastOutSlowInEasing)

@Composable
internal fun Label(text: String, size: Int = 15, color: Color = Color.White, lines: Int = 1) {
    BasicText(text, maxLines = lines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(color, size.sp, if (size >= 19) FontWeight.Bold else FontWeight.Medium))
}

@Composable
internal fun Action(
    tag: String, title: String, modifier: Modifier = Modifier, description: String = title, onClick: () -> Unit,
) {
    var focus by remember { mutableStateOf(false) }
    val clicks = remember { ClickGuard() }
    Box(modifier.onFocusChanged { focus = it.isFocused }
        .background(if (focus) mint else panel, RoundedCornerShape(12.dp))
        .onPreviewKeyEvent {
            // A new physical key press is intentional, including rapid ±10 s presses.
            if (it.type == KeyEventType.KeyDown) clicks.reset()
            false
        }
        .clickable(role = Role.Button) {
            if (clicks.accept(SystemClock.elapsedRealtime())) onClick()
        }
        // Keep the label and click on one node, without a second spoken text child.
        .clearAndSetSemantics {
            contentDescription = description
            testTag = tag
            testTagsAsResourceId = true
        }
        .padding(10.dp), contentAlignment = Alignment.Center) {
        Label(title, 14, if (focus) ink else Color.White)
    }
}

internal fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
