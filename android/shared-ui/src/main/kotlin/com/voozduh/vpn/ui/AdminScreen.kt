package com.voozduh.vpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voozduh.vpn.AdminDevice
import com.voozduh.vpn.AdminUser

/** Управление пользователями в приложении (только для админа). */
@Composable
fun AdminScreen(
    users: List<AdminUser>,
    traffic: Pair<Long, Long>,   // трафик сервера: за месяц, за всё время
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
    onTrusted: (AdminUser) -> Unit,
    onDevices: (AdminUser, Int) -> Unit,
    onQuota: (AdminUser, Int?) -> Unit,
    onDeleteDevice: (AdminUser, AdminDevice) -> Unit,
    onCreateLink: (AdminUser, String) -> Unit,
    issuedLink: Pair<String, String>?,      // название устройства, ссылка — показать и «Поделиться»
    onIssuedLinkDismiss: () -> Unit,
    onShareText: (String) -> Unit,
    onDelete: (AdminUser) -> Unit,
    onShare: (username: String, password: String) -> Unit,
    onIssuedDismiss: () -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AdminUser?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var limitFor by remember { mutableStateOf<AdminUser?>(null) }
    var linkFor by remember { mutableStateOf<AdminUser?>(null) }
    var quotaFor by remember { mutableStateOf<AdminUser?>(null) }

    PosterBackground(bandAt = null) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← Назад", color = Palette.Ink, fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onRefresh, enabled = !busy) { Text("Обновить", color = Palette.Ink) }
            }
            Caption("ЧАСТНАЯ СЕТЬ")
            Display("ЛЮДИ", 54.sp)
            Text(
                "Трафик сервера: за месяц ${formatBytes(traffic.first)} · всего ${formatBytes(traffic.second)}",
                color = Palette.Ink, fontSize = 14.sp,
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp), color = Palette.Red, trackColor = Palette.Faded)
            else Spacer(Modifier.height(10.dp))
            if (error != null) Text(error, color = Palette.Red, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
            Spacer(Modifier.height(10.dp))
            PosterButton("+ ДОБАВИТЬ", enabled = true, loading = false) { creating = true }
            Spacer(Modifier.height(14.dp))
            if (users.isEmpty() && !busy) Text("Пока никого. Нажми «Добавить».", color = Palette.Muted, fontSize = 15.sp)
            else PosterCard(Modifier.fillMaxWidth().weight(1f, fill = false), padding = 14.dp) {
                LazyColumn(contentPadding = PaddingValues(vertical = 2.dp)) {
                    itemsIndexed(users, key = { _, u -> u.id }) { i, u ->
                        if (i > 0) HorizontalDivider(color = Palette.Ink)
                        UserRow(i + 1, u) { selected = u }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (creating) CreateUserDialog(onDismiss = { creating = false }) { name, pw, days, note ->
        creating = false
        onCreate(name, pw, days, note)
    }

    selected?.let { u ->
        val close = { selected = null }
        PosterDialog(
            title = u.username,
            onDismiss = close,
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Доступ до: " + (u.expiresAt?.let { formatDate(it) } ?: "бессрочно"), color = Palette.Muted)
                    Text("Трафик: за месяц ${formatBytes(u.trafficMonth)} · всего ${formatBytes(u.trafficTotal)}", color = Palette.Muted)
                    Text(
                        if (u.trusted) "Устройства: любые, ссылки для iPhone" else "Устройства: ${u.devices} из ${u.maxDevices}",
                        color = Palette.Muted,
                    )
                    Spacer(Modifier.height(8.dp))
                    Action(if (u.enabled) "Выключить доступ" else "Включить доступ") { close(); onToggle(u) }
                    Action("Новый пароль и поделиться (отключит его устройства)") { close(); onNewPassword(u) }
                    Action("Продлить на 30 дней") { close(); onExpiry(u, 30) }
                    Action("Сделать бессрочным") { close(); onExpiry(u, null) }
                    if (!u.trusted) Action("Лимит устройств: ${u.maxDevices}") { close(); limitFor = u }
                    Action("Лимит трафика: " + (u.monthlyGb?.let { "$it ГБ в месяц" } ?: "нет")) { close(); quotaFor = u }
                    Action("+ Ссылка для устройства (iPhone, Happ)") { close(); linkFor = u }
                    for (d in u.deviceList) {
                        val label = "${d.name.ifBlank { "устройство" }} (${platformName(d.platform)}) · ${formatDateTime(d.lastSeen)}"
                        if (d.isLink && d.linkUrl.isNotBlank()) Action("Поделиться ссылкой: ${d.name}") { close(); onShareText(d.linkUrl) }
                        Action("Отключить: $label") {
                            close(); confirm = "Отключить у ${u.username} устройство «$label»?" to { onDeleteDevice(u, d) }
                        }
                    }
                    if (u.trusted) Action("Запретить ссылки iPhone (отключит его устройства)") {
                        close(); confirm = "Запретить ${u.username} ссылки? Ключи перевыпустятся, останется только приложение на одном устройстве." to { onTrusted(u) }
                    } else Action("Разрешить ссылки для iPhone и любые устройства") { close(); onTrusted(u) }
                    Action("Новые ключи (отключит его устройства)") {
                        close(); confirm = "Выдать ${u.username} новые ключи? Старые устройства отключатся." to { onRotate(u) }
                    }
                    Action("Удалить", Palette.Red) {
                        close(); confirm = "Удалить ${u.username}?" to { onDelete(u) }
                    }
                }
            },
            confirm = { DialogButton("Закрыть", Palette.Muted, onClick = close) },
        )
    }

    quotaFor?.let { u ->
        PosterDialog(
            title = "Лимит трафика",
            onDismiss = { quotaFor = null },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Сколько ${u.username} может потратить за месяц. Исчерпал — все его устройства и ссылки отключатся до 1-го числа.", color = Palette.Muted)
                    Spacer(Modifier.height(8.dp))
                    Action(if (u.monthlyGb == null) "Без лимита — сейчас" else "Без лимита") { quotaFor = null; onQuota(u, null) }
                    for (gb in listOf(10, 30, 50, 100, 200)) {
                        Action(if (gb == u.monthlyGb) "$gb ГБ — сейчас" else "$gb ГБ") { quotaFor = null; onQuota(u, gb) }
                    }
                }
            },
            confirm = { DialogButton("Отмена", Palette.Muted) { quotaFor = null } },
        )
    }

    linkFor?.let { u ->
        var name by rememberSaveable { mutableStateOf("") }
        PosterDialog(
            title = "Ссылка",
            onDismiss = { linkFor = null },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Отдельная ссылка для одного устройства ${u.username} (iPhone, Happ, v2RayTun). Считается в лимит, отключается отдельно.", color = Palette.Muted)
                    Field(name, { name = it }, "Название, например «iPhone Маши»")
                }
            },
            confirm = { DialogButton("Создать", Palette.Red) { linkFor = null; onCreateLink(u, name) } },
            dismiss = { DialogButton("Отмена", Palette.Muted) { linkFor = null } },
        )
    }

    issuedLink?.let { (name, url) ->
        PosterDialog(
            title = "Ссылка готова",
            onDismiss = onIssuedLinkDismiss,
            text = {
                SelectionContainer {
                    Column {
                        Text(name, color = Palette.Ink, fontWeight = FontWeight.SemiBold)
                        Text(url, color = Palette.Ink, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("Отправь её: добавляется в Happ или v2RayTun («+» → из буфера).", color = Palette.Muted, fontSize = 13.sp)
                    }
                }
            },
            confirm = { DialogButton("Поделиться", Palette.Red) { onShareText(url) } },
            dismiss = { DialogButton("Готово", Palette.Muted, onClick = onIssuedLinkDismiss) },
        )
    }

    limitFor?.let { u ->
        PosterDialog(
            title = "Устройств",
            onDismiss = { limitFor = null },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Сколько устройств может быть у ${u.username} одновременно. Лишние (давно не использованные) отключатся.", color = Palette.Muted)
                    Spacer(Modifier.height(8.dp))
                    for (n in 1..5) Action(if (n == u.maxDevices) "$n — сейчас" else "$n") { limitFor = null; onDevices(u, n) }
                }
            },
            confirm = { DialogButton("Отмена", Palette.Muted) { limitFor = null } },
        )
    }

    confirm?.let { (msg, action) ->
        PosterDialog(
            title = "Точно?",
            onDismiss = { confirm = null },
            text = { Text(msg, color = Palette.Muted) },
            confirm = { DialogButton("Да", Palette.Red) { confirm = null; action() } },
            dismiss = { DialogButton("Отмена", Palette.Muted) { confirm = null } },
        )
    }

    issued?.let { (name, pw) ->
        PosterDialog(
            title = "Доступ готов",
            onDismiss = onIssuedDismiss,
            text = {
                SelectionContainer {
                    Column {
                        Text("Логин: $name", color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text("Пароль: $pw", color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Text("Пароль больше нигде не показывается — отправь его сейчас.", color = Palette.Muted, fontSize = 13.sp)
                    }
                }
            },
            confirm = { DialogButton("Поделиться", Palette.Red) { onShare(name, pw) } },
            dismiss = { DialogButton("Готово", Palette.Muted, onClick = onIssuedDismiss) },
        )
    }
}

@Composable
private fun UserRow(n: Int, u: AdminUser, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Display("%02d".format(n), 22.sp, modifier = Modifier.width(34.dp))
        Column(Modifier.weight(1f)) {
            Text(
                u.username, color = Palette.Ink, fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
                textDecoration = if (u.enabled) null else TextDecoration.LineThrough,
            )
            Text(
                (u.expiresAt?.let { "до " + formatDate(it) } ?: "бессрочно") + " · ${formatBytes(u.trafficMonth)}" + (u.monthlyGb?.let { " из $it ГБ" } ?: " за месяц") +
                    (if (u.trusted) " · iPhone" else " · ${u.devices}/${u.maxDevices} устр.") +
                    (if (u.note.isNotBlank()) " · ${u.note}" else ""),
                color = Palette.Ink, fontSize = 14.sp, maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        Chip(u)
    }
}

@Composable
private fun Chip(u: AdminUser) {
    val shape = RoundedCornerShape(8.dp)
    val text = when {
        !u.enabled -> "ВЫКЛ"
        u.quotaExceeded -> "ЛИМИТ"
        !u.active -> "ИСТЁК"
        else -> "ВКЛ"
    }
    val on = text == "ВКЛ"
    Text(
        text,
        color = if (on) Palette.Paper else Palette.Red,
        fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 1.sp,
        modifier = Modifier
            .clip(shape)
            .then(if (on) Modifier.background(Palette.Ink) else Modifier.border(2.dp, Palette.Red, shape))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun Action(text: String, color: Color = Palette.Ink, onClick: () -> Unit) {
    Text(
        text, color = color, fontSize = 16.sp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
    )
}

@Composable
private fun CreateUserDialog(onDismiss: () -> Unit, onCreate: (String, String, Int?, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var pw by rememberSaveable { mutableStateOf("") }
    var days by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    val nameOk = Regex("^[A-Za-z0-9_.-]{3,32}$").matches(name.trim())
    val pwOk = pw.isBlank() || pw.trim().length >= 6
    val daysOk = days.isBlank() || days.toIntOrNull()?.let { it in 0..3650 } == true
    PosterDialog(
        title = "Новый друг",
        onDismiss = onDismiss,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it }, "Логин (латиница)")
                Field(pw, { pw = it }, "Пароль (пусто — придумаю сам)")
                Field(days, { days = it.filter(Char::isDigit) }, "Дней (пусто — бессрочно)", keyboard = KeyboardType.Number)
                Field(note, { note = it }, "Заметка")
                if (name.isNotBlank() && !nameOk) Text("Логин: 3–32 символа, латиница/цифры/._-", color = Palette.Red, fontSize = 13.sp)
                if (!pwOk) Text("Пароль минимум 6 символов", color = Palette.Red, fontSize = 13.sp)
            }
        },
        confirm = {
            DialogButton("Создать", Palette.Red, enabled = nameOk && pwOk && daysOk) {
                onCreate(name, pw, days.toIntOrNull()?.takeIf { it > 0 }, note)
            }
        },
        dismiss = { DialogButton("Отмена", Palette.Muted, onClick = onDismiss) },
    )
}

private fun platformName(p: String) = when (p) {
    "android" -> "Android"
    "windows" -> "Windows"
    "link" -> "ссылка"
    else -> p.ifBlank { "?" }
}
