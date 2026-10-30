package com.voozduh.vpn.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voozduh.vpn.AdminUser

/** Управление пользователями в приложении (только для админа). */
@Composable
fun AdminScreen(
    users: List<AdminUser>,
    busy: Boolean,
    error: String?,
    issued: Pair<String, String>?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onCreate: (username: String, password: String, days: Int?, note: String) -> Unit,
    onToggle: (AdminUser) -> Unit,
    onNewPassword: (AdminUser) -> Unit,
    onExpiry: (AdminUser, Int?) -> Unit,
    onRotate: (AdminUser) -> Unit,
    onDelete: (AdminUser) -> Unit,
    onShare: (username: String, password: String) -> Unit,
    onIssuedDismiss: () -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AdminUser?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    AirBackground {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← Назад", color = Palette.Muted) }
                Spacer(Modifier.weight(1f))
                Text("Пользователи", color = Palette.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onRefresh, enabled = !busy) { Text("Обновить", color = Palette.Sky) }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Sky, trackColor = Palette.Glass)
            else Spacer(Modifier.height(4.dp))
            if (error != null) Text(error, color = Palette.Error, fontSize = 14.sp, modifier = Modifier.padding(8.dp))
            Spacer(Modifier.height(8.dp))
            GradientButton("+ Добавить друга", enabled = true, loading = false) { creating = true }
            Spacer(Modifier.height(12.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(users, key = { it.id }) { u ->
                    GlassCard(Modifier.fillMaxWidth().clickable { selected = u }) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(u.username, color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                                Spacer(Modifier.weight(1f))
                                StatusChip(u)
                            }
                            Text(
                                "до: " + (u.expiresAt?.let { formatDate(it) } ?: "бессрочно") +
                                    (if (u.note.isNotBlank()) " · ${u.note}" else ""),
                                color = Palette.Muted, fontSize = 13.sp,
                            )
                        }
                    }
                }
            }
        }
    }

    if (creating) CreateUserDialog(onDismiss = { creating = false }) { name, pw, days, note ->
        creating = false
        onCreate(name, pw, days, note)
    }

    selected?.let { u ->
        val close = { selected = null }
        DarkDialog(
            title = u.username,
            onDismiss = close,
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Доступ до: " + (u.expiresAt?.let { formatDate(it) } ?: "бессрочно"), color = Palette.Muted)
                    Spacer(Modifier.height(8.dp))
                    Action(if (u.enabled) "Выключить доступ" else "Включить доступ") { close(); onToggle(u) }
                    Action("Новый пароль (и поделиться)") { close(); onNewPassword(u) }
                    Action("Продлить на 30 дней") { close(); onExpiry(u, 30) }
                    Action("Сделать бессрочным") { close(); onExpiry(u, null) }
                    Action("Новые ключи (отключит его устройства)") {
                        close(); confirm = "Выдать ${u.username} новые ключи? Старые устройства отключатся." to { onRotate(u) }
                    }
                    Action("Удалить", Palette.Error) {
                        close(); confirm = "Удалить ${u.username}?" to { onDelete(u) }
                    }
                }
            },
            confirm = { TextButton(onClick = close) { Text("Закрыть", color = Palette.Muted) } },
        )
    }

    confirm?.let { (msg, action) ->
        DarkDialog(
            title = "Точно?",
            onDismiss = { confirm = null },
            text = { Text(msg, color = Palette.Muted) },
            confirm = { TextButton(onClick = { confirm = null; action() }) { Text("Да", color = Palette.Error) } },
            dismiss = { TextButton(onClick = { confirm = null }) { Text("Отмена", color = Palette.Muted) } },
        )
    }

    issued?.let { (name, pw) ->
        DarkDialog(
            title = "Доступ готов",
            onDismiss = onIssuedDismiss,
            text = {
                SelectionContainer {
                    Column {
                        Text("Логин: $name", color = Palette.Text, fontSize = 17.sp)
                        Text("Пароль: $pw", color = Palette.Text, fontSize = 17.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("Пароль больше нигде не показывается — отправь его сейчас.", color = Palette.Muted, fontSize = 13.sp)
                    }
                }
            },
            confirm = { TextButton(onClick = { onShare(name, pw) }) { Text("Поделиться", color = Palette.Sky) } },
            dismiss = { TextButton(onClick = onIssuedDismiss) { Text("Готово", color = Palette.Muted) } },
        )
    }
}

@Composable
private fun StatusChip(u: AdminUser) {
    val (text, color) = when {
        !u.enabled -> "выключен" to Palette.Error
        !u.active -> "истёк" to Palette.Error
        else -> "активен" to Palette.Mint
    }
    Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Action(text: String, color: Color = Palette.Text, onClick: () -> Unit) {
    Text(
        text, color = color, fontSize = 16.sp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
    )
}

@Composable
private fun DarkDialog(
    title: String,
    onDismiss: () -> Unit,
    text: @Composable () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: (@Composable () -> Unit)? = null,
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = text,
    confirmButton = confirm,
    dismissButton = dismiss,
    containerColor = Palette.BgBottom,
    titleContentColor = Palette.Text,
    textContentColor = Palette.Muted,
)

@Composable
private fun CreateUserDialog(onDismiss: () -> Unit, onCreate: (String, String, Int?, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var pw by rememberSaveable { mutableStateOf("") }
    var days by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    val nameOk = Regex("^[A-Za-z0-9_.-]{3,32}$").matches(name.trim())
    val pwOk = pw.isBlank() || pw.trim().length >= 6
    val daysOk = days.isBlank() || days.toIntOrNull()?.let { it in 0..3650 } == true
    DarkDialog(
        title = "Новый друг",
        onDismiss = onDismiss,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it }, "Логин (латиница)")
                Field(pw, { pw = it }, "Пароль (пусто — придумаю сам)")
                Field(days, { days = it.filter(Char::isDigit) }, "Дней (пусто — бессрочно)", keyboard = KeyboardType.Number)
                Field(note, { note = it }, "Заметка")
                if (name.isNotBlank() && !nameOk) Text("Логин: 3–32 символа, латиница/цифры/._-", color = Palette.Error, fontSize = 13.sp)
                if (!pwOk) Text("Пароль минимум 6 символов", color = Palette.Error, fontSize = 13.sp)
            }
        },
        confirm = {
            TextButton(onClick = { onCreate(name, pw, days.toIntOrNull()?.takeIf { it > 0 }, note) }, enabled = nameOk && pwOk && daysOk) {
                Text("Создать", color = Palette.Sky)
            }
        },
        dismiss = { TextButton(onClick = onDismiss) { Text("Отмена", color = Palette.Muted) } },
    )
}
