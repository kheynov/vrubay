package ru.kheynov.vrubay.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

@Composable
internal fun DigitalClock(modifier: Modifier = Modifier) {
    val digits by produceState(initialValue = LocalTime.now().format(clockFormat)) {
        while (true) {
            val now = LocalTime.now()
            value = now.format(clockFormat)
            delay(60_000L - now.second * 1000L - now.nano / 1_000_000L)
        }
    }
    BasicText(
        text = buildAnnotatedString {
            append(digits.take(2))
            withStyle(SpanStyle(color = mint)) { append(':') }
            append(digits.takeLast(2))
        },
        modifier = modifier,
        style = TextStyle(
            color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 24.sp,
            letterSpacing = 0.6.sp, fontFeatureSettings = "tnum",
        ),
    )
}
