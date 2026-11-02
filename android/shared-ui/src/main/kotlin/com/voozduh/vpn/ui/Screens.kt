package com.voozduh.vpn.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voozduh.vpn.AppVersion
import com.voozduh.vpn.Demo
import com.voozduh.vpn.Profile
import com.voozduh.vpn.VpnStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- общие элементы плаката ----------

/** Бумага с косой полосой. [bandAt] — где по высоте экрана проходит полоса (0..1), null — без полосы. */
@Composable
fun PosterBackground(band: Color = Palette.Ink, bandAt: Float? = 0.22f, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Palette.Paper)) {
        if (bandAt != null) Canvas(Modifier.fillMaxSize()) {
            val h = size.width * 0.18f
            val cy = size.height * bandAt
            rotate(-14f, Offset(size.width / 2, cy)) {
                drawRoundRect(band, Offset(-size.width * 0.2f, cy - h / 2), Size(size.width * 1.12f, h), CornerRadius(h / 2))
            }
        }
        content()
    }
}

@Composable
internal fun Display(text: String, size: TextUnit, color: Color = Palette.Ink, modifier: Modifier = Modifier, spacing: TextUnit = 1.sp) =
    Text(text, modifier, color = color, fontFamily = Fonts.Display, fontWeight = FontWeight.Black, fontSize = size, letterSpacing = spacing, lineHeight = size, maxLines = 1)

/** Маленькая подпись капсом с разрядкой. */
@Composable
internal fun Caption(text: String, color: Color = Palette.Ink) =
    Text(text, color = color, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 3.sp)

/** Карточка: чёрная рамка, скруглённые углы, бумага внутри (перекрывает полосу). */
@Composable
internal fun PosterCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .clip(shape)
            .background(Palette.Paper)
            .border(3.dp, Palette.Ink, shape)
            .padding(horizontal = padding, vertical = 6.dp)
    ) { content() }
}

/** Плакатная кнопка с тенью-смещением; при нажатии «вдавливается» в тень. */
@Composable
internal fun PosterButton(text: String, enabled: Boolean, loading: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val active = enabled && !loading
    val push by animateDpAsState(if (pressed && active) 6.dp else 0.dp, tween(80), label = "push")
    Box(Modifier.fillMaxWidth().height(62.dp)) {
        if (enabled) Box(Modifier.fillMaxWidth().padding(end = 6.dp).height(56.dp).offset(6.dp, 6.dp).clip(shape).background(Palette.Ink))
        Box(
            Modifier
                .fillMaxWidth()
                .padding(end = 6.dp)
                .height(56.dp)
                .offset(push, push)
                .clip(shape)
                .background(if (enabled) Palette.Red else Palette.Faded)
                .clickable(interactionSource = interaction, indication = null, enabled = active, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) CircularProgressIndicator(Modifier.size(24.dp), color = Palette.Paper, strokeWidth = 2.5.dp)
            else Display(text, 28.sp, Palette.Paper)
        }
    }
}

@Composable
internal fun Field(value: String, onChange: (String) -> Unit, label: String, password: Boolean = false, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard, imeAction = ImeAction.Next),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Palette.Ink,
            unfocusedTextColor = Palette.Ink,
            focusedBorderColor = Palette.Ink,
            unfocusedBorderColor = Palette.Muted,
            focusedLabelColor = Palette.Ink,
            unfocusedLabelColor = Palette.Muted,
            cursorColor = Palette.Red,
            focusedContainerColor = Palette.Paper,
            unfocusedContainerColor = Palette.Paper,
        ),
    )
}

@Composable
internal fun PosterDialog(
    title: String,
    onDismiss: () -> Unit,
    text: @Composable () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: (@Composable () -> Unit)? = null,
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Display(title.uppercase(), 30.sp) },
    text = text,
    confirmButton = confirm,
    dismissButton = dismiss,
    shape = RoundedCornerShape(18.dp),
    containerColor = Palette.Paper,
    titleContentColor = Palette.Ink,
    textContentColor = Palette.Ink,
)

@Composable
internal fun DialogButton(text: String, color: Color = Palette.Ink, enabled: Boolean = true, onClick: () -> Unit) =
    TextButton(onClick = onClick, enabled = enabled) {
        Text(text, color = if (enabled) color else Palette.Faded, fontWeight = FontWeight.SemiBold)
    }

@Composable
fun ImportConfirmDialog(host: String, onResult: (Boolean) -> Unit) {
    PosterDialog(
        title = "Подключиться?",
        onDismiss = { onResult(false) },
        text = { Text("$host\n\nВесь трафик пойдёт через этот сервер. Подтверждай, только если ссылку дал администратор.") },
        confirm = { DialogButton("Подключиться", Palette.Red) { onResult(true) } },
        dismiss = { DialogButton("Отмена", Palette.Muted) { onResult(false) } },
    )
}

// ---------- вход ----------

@Composable
fun LoginScreen(
    server: String,
    onServerChange: (String) -> Unit,
    busy: Boolean,
    error: String?,
    onLogin: (String, String) -> Unit,
) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var editServer by rememberSaveable { mutableStateOf(server.isBlank()) }

    PosterBackground(band = Palette.Red, bandAt = 0.3f) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Display("ВОЗДУХ", 72.sp, spacing = 2.sp)
                    Caption("ЧАСТНАЯ СЕТЬ · VPN")
                }
                Column(Modifier.padding(top = 140.dp)) {
                    PosterCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Field(username, { username = it }, "Логин")
                            Field(password, { password = it }, "Пароль", password = true)
                            AnimatedVisibility(editServer) {
                                Field(server, onServerChange, "Сервер (адрес из кабинета)", keyboard = KeyboardType.Uri)
                            }
                            if (error != null) Text(error, color = Palette.Red, fontSize = 14.sp)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    val demo = Demo.matches(username, password)
                    PosterButton("ВОЙТИ", enabled = username.isNotBlank() && password.isNotBlank() && (server.isNotBlank() || demo), loading = busy) {
                        onLogin(username, password)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (!editServer) DialogButton("Изменить сервер", Palette.Muted) { editServer = true }
                    SupportLink()
                }
            }
        }
    }
}

// ---------- главный экран ----------

@Composable
fun HomeScreen(
    profile: Profile,
    status: VpnStatus,
    onToggle: () -> Unit,
    onLogout: () -> Unit,
    onAdmin: (() -> Unit)? = null,   // только для админа
    update: AppVersion? = null,
    updateProgress: Float? = null,
    updateError: String? = null,
    onUpdate: () -> Unit = {},
    version: String = "",
) {
    val connected = status is VpnStatus.Connected && profile.active
    val band by animateColorAsState(if (connected) Palette.Red else Palette.Ink, tween(500), label = "band")
    PosterBackground(band = band) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Display("ВОЗДУХ", 30.sp, spacing = 2.sp)
                Spacer(Modifier.weight(1f))
                if (onAdmin != null) TextButton(onClick = onAdmin) {
                    Text("Пользователи", color = Palette.Ink, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)
                }
                TextButton(onClick = onLogout) { Text("Выйти", color = Palette.Ink) }
            }
            Caption("ЧАСТНАЯ СЕТЬ")
            if (update != null) {
                Spacer(Modifier.height(12.dp))
                UpdateBanner(update, updateProgress, updateError, onUpdate)
            }

            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                PowerButton(status, profile.active, onToggle)
            }
            Spacer(Modifier.weight(1f))

            StatusText(status, profile.active, profile.reason)
            Spacer(Modifier.height(20.dp))
            PosterCard(Modifier.fillMaxWidth()) {
                Column {
                    InfoRow("Аккаунт", profile.username)
                    HorizontalDivider(color = Palette.Ink)
                    InfoRow("Доступ до", profile.expiresAt?.let { formatDate(it) } ?: "бессрочно")
                    HorizontalDivider(color = Palette.Ink)
                    profile.monthlyGb?.let { gb ->
                        InfoRow("Трафик за месяц", "${formatBytes(profile.trafficMonth)} из $gb ГБ")
                        HorizontalDivider(color = Palette.Ink)
                    }
                    InfoRow("Версия", version)
                }
            }
            SupportLink()
        }
    }
}

const val SUPPORT_TELEGRAM = "deduril"

/** «Поддержка: @deduril в Telegram» — открывает Telegram (на Android и Windows). */
@Composable
internal fun SupportLink() {
    val uri = LocalUriHandler.current
    Text(
        "Поддержка: @$SUPPORT_TELEGRAM в Telegram",
        color = Palette.Muted, fontSize = 14.sp, textDecoration = TextDecoration.Underline,
        modifier = Modifier
            .clickable { runCatching { uri.openUri("https://t.me/$SUPPORT_TELEGRAM") } }
            .padding(vertical = 8.dp),
    )
}

/** «Есть новая версия» + кнопка; во время скачивания — проценты. */
@Composable
private fun UpdateBanner(v: AppVersion, progress: Float?, error: String?, onUpdate: () -> Unit) {
    PosterCard(Modifier.fillMaxWidth(), padding = 14.dp) {
        Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Caption("ОБНОВЛЕНИЕ")
                    Text("Версия ${v.name}", color = Palette.Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                }
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier
                        .clip(shape)
                        .background(if (progress == null) Palette.Red else Palette.Faded)
                        .clickable(enabled = progress == null, onClick = onUpdate)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Display(if (progress == null) "ОБНОВИТЬ" else "${(progress * 100).toInt()}%", 22.sp, Palette.Paper)
                }
            }
            if (error != null) Text(error, color = Palette.Red, fontSize = 14.sp)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(label, color = Palette.Ink, fontSize = 16.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = Palette.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StatusText(status: VpnStatus, active: Boolean, reason: String? = null) {
    val (title, color) = when {
        !active -> "ДОСТУП ЗАКРЫТ" to Palette.Red
        status is VpnStatus.Connected -> "ПОДКЛЮЧЕНО" to Palette.Red
        status is VpnStatus.Connecting -> "ПОДКЛЮЧЕНИЕ…" to Palette.Ink
        status is VpnStatus.Stopping -> "ОТКЛЮЧЕНИЕ…" to Palette.Ink
        status is VpnStatus.Failed -> "ОШИБКА" to Palette.Red
        else -> "ОТКЛЮЧЕНО" to Palette.Ink
    }
    val sub = when {
        !active && reason == "quota" -> "Лимит трафика на месяц исчерпан — доступ вернётся 1-го числа"
        !active -> "Напиши администратору, чтобы продлить доступ"
        status is VpnStatus.Failed -> status.message
        else -> null
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Caption("СОСТОЯНИЕ")
        Display(title, 54.sp, color)
        if (sub != null) Text(sub, color = if (active) Palette.Red else Palette.Muted, fontSize = 15.sp)
    }
}

/** Большой круг: чёрный — подключить, красный — отключить. Тень-смещение, при нажатии вдавливается. */
@Composable
private fun PowerButton(status: VpnStatus, active: Boolean, onClick: () -> Unit) {
    val connected = status is VpnStatus.Connected
    val busy = status is VpnStatus.Connecting || status is VpnStatus.Stopping
    val enabled = active && status !is VpnStatus.Stopping
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val push by animateDpAsState(if (pressed && enabled) 10.dp else 0.dp, tween(90), label = "push")
    val face by animateColorAsState(
        when { !active -> Palette.Faded; connected -> Palette.Red; else -> Palette.Ink }, tween(400), label = "face",
    )
    val shadow by animateColorAsState(if (connected) Palette.Ink else Palette.Red, tween(400), label = "shadow")
    // вращение создаётся только во время подключения — в покое кадры не перерисовываются
    val spin = if (busy) {
        rememberInfiniteTransition(label = "spin")
            .animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "spin").value
    } else 0f

    val d = 230.dp
    Box(Modifier.size(d + 10.dp)) {
        if (active) Box(Modifier.size(d).offset(10.dp, 10.dp).clip(CircleShape).background(shadow))
        Box(
            Modifier
                .size(d)
                .offset(push, push)
                .clip(CircleShape)
                .background(face)
                .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) Canvas(Modifier.fillMaxSize().padding(12.dp)) {
                rotate(spin) {
                    drawArc(Palette.Red, 0f, 80f, false, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val label = when {
                    !active -> "НЕТ ДОСТУПА"
                    connected -> "ОТКЛЮЧИТЬ"
                    busy -> "ЖДИ…"
                    else -> "ПОДКЛЮЧИТЬ"
                }
                Display(label, 34.sp, Palette.Paper)
                if (connected && status is VpnStatus.Connected) {
                    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(status) {
                        while (true) { now = System.currentTimeMillis(); delay(1000) }
                    }
                    Text(formatDuration(now - status.since), color = Palette.Paper, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = 2.sp)
                }
            }
        }
    }
}

internal fun formatDateTime(unix: Long): String =
    if (unix <= 0) "—" else SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(unix * 1000))

internal fun formatDate(unix: Long): String =
    SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(unix * 1000))

/** Байты по-русски: 512 Б, 300 КБ, 5.0 МБ, 3.5 ГБ. */
fun formatBytes(n: Long): String {
    var size = n.coerceAtLeast(0).toDouble()
    for (unit in listOf("Б", "КБ", "МБ", "ГБ")) {
        if (size < 1024) return if (unit == "Б" || unit == "КБ") "%.0f %s".format(Locale.US, size, unit) else "%.1f %s".format(Locale.US, size, unit)
        size /= 1024
    }
    return "%.2f ТБ".format(Locale.US, size)
}

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
