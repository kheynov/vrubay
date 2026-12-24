package ru.kheynov.vrubay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.kheynov.vrubay.presentation.*

@Composable
internal fun ServerScreen(state: UiState, send: (Intent) -> Unit) {
    val editor = state.editor
    val first = remember { FocusRequester() }
    val submit = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    fun focusSubmit() {
        keyboard?.hide()
        submit.requestFocus()
    }
    BackHandler(editor != null && (state.origin != null || editor.checking)) { send(Intent.Cancel) }
    Box(Modifier.fillMaxSize().background(ink), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 570.dp).fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Label("В Р У Б А Й    /    ТВ", 16, mint)
            if (editor != null) {
                Label("Подключиться к серверу", 28)
                state.origin?.let { Label("Текущий адрес: $it", 14, dim) }
                var focused by remember { mutableStateOf(false) }
                BasicTextField(
                    value = editor.text, onValueChange = { send(Intent.Edit(it)) },
                    singleLine = true, readOnly = editor.checking,
                    textStyle = TextStyle(Color.White, 19.sp), cursorBrush = SolidColor(mint),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusSubmit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(first).onFocusChanged { focused = it.isFocused }
                        .onPreviewKeyEvent {
                            if (it.key != Key.DirectionDown) return@onPreviewKeyEvent false
                            if (it.type == KeyEventType.KeyDown) focusSubmit()
                            true
                        }
                        .background(panel, surface).border(2.dp, if (focused) mint else panel, surface)
                        .padding(16.dp).semantics {
                            contentDescription = "Адрес сервера"
                            testTag = "server_address"
                            testTagsAsResourceId = true
                        },
                    decorationBox = { input ->
                        Box {
                            if (editor.text.isEmpty()) Label("IP:порт или https://", 18, dim)
                            input()
                        }
                    },
                )
                Label("Например: 192.168.1.50:8080 или https://music.example.com", 14, dim, 2)
                if (editor.text.isNotBlank() && !editor.text.startsWith("https://", true)) {
                    Label("HTTP без шифрования — только в доверенной сети.", 14, Color(0xFFFFCE83), 2)
                }
                editor.error?.let { Label(it, 15, Color(0xFFFF9999), 2) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Action("connect", if (editor.checking) "Проверяем…" else "Подключиться", Modifier.focusRequester(submit)) {
                        if (!editor.checking) send(Intent.Submit)
                    }
                    if (state.origin != null || editor.checking) {
                        Action("cancel_server", "Отмена") { send(Intent.Cancel) }
                    }
                }
                LaunchedEffect(Unit) { first.requestFocus() }
            } else {
                Label(if (state.error == null) "Подключаемся…" else "Не удалось подключиться", 26)
                state.origin?.let { Label(it, 16, dim) }
                state.error?.let { Label(it, 17, Color(0xFFFF9999), 2) }
                if (state.initialized) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (state.error != null) {
                            Action("retry_server", "Повторить", Modifier.focusRequester(first)) { send(Intent.Retry) }
                        }
                        Action("change_server", "Сменить сервер",
                            if (state.error == null) Modifier.focusRequester(first) else Modifier) { send(Intent.ChangeServer) }
                        if (state.saved != null && state.saved != state.origin) {
                            Action("restore_server", "Вернуться") { send(Intent.ReturnToSaved) }
                        }
                    }
                    LaunchedEffect(state.error) { first.requestFocus() }
                }
            }
        }
    }
}
