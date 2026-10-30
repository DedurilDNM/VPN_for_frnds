package com.voozduh.vpn.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voozduh.vpn.Demo
import com.voozduh.vpn.Profile
import com.voozduh.vpn.VpnStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- фон «воздух» ----------

@Composable
fun AirBackground(content: @Composable BoxScope.() -> Unit) {
    val t = rememberInfiniteTransition(label = "air")
    val drift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Reverse), label = "drift")
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Palette.BgTop, Palette.BgBottom)))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            blob(Offset(size.width * (0.15f + 0.2f * drift), size.height * 0.18f), size.width * 0.7f, Palette.Periwinkle.copy(alpha = 0.22f))
            blob(Offset(size.width * (0.95f - 0.25f * drift), size.height * 0.55f), size.width * 0.8f, Palette.Sky.copy(alpha = 0.14f))
            blob(Offset(size.width * (0.3f + 0.15f * drift), size.height * 0.95f), size.width * 0.6f, Palette.Mint.copy(alpha = 0.10f))
        }
        content()
    }
}

private fun DrawScope.blob(center: Offset, radius: Float, color: Color) =
    drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), center, radius), radius, center)

@Composable
private fun Logo(modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("VOOZDUH", color = Palette.Text, fontSize = 30.sp, fontWeight = FontWeight.Black, letterSpacing = 6.sp)
        Text("V P N", color = Palette.Sky, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 4.sp)
    }
}

@Composable
internal fun GlassCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Palette.Glass)
            .border(1.dp, Palette.GlassBorder, RoundedCornerShape(24.dp))
            .padding(20.dp)
    ) { content() }
}

@Composable
internal fun GradientButton(text: String, enabled: Boolean, loading: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (enabled) Brush.horizontalGradient(listOf(Palette.Periwinkle, Palette.Sky))
                else Brush.horizontalGradient(listOf(Palette.Glass, Palette.Glass))
            )
            .clickable(enabled = enabled && !loading, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(24.dp), color = Palette.BgTop, strokeWidth = 2.5.dp)
        else Text(text, color = Palette.BgTop, fontWeight = FontWeight.Bold, fontSize = 17.sp)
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
        shape = RoundedCornerShape(16.dp),
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard, imeAction = ImeAction.Next),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Palette.Sky,
            unfocusedBorderColor = Palette.GlassBorder,
            focusedLabelColor = Palette.Sky,
            unfocusedLabelColor = Palette.Muted,
            cursorColor = Palette.Sky,
            focusedContainerColor = Palette.Glass,
            unfocusedContainerColor = Palette.Glass,
        ),
    )
}

@Composable
fun ImportConfirmDialog(host: String, onResult: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onResult(false) },
        title = { Text("Подключиться к серверу?") },
        text = { Text("$host\n\nВесь трафик пойдёт через этот сервер. Подтверждай, только если ссылку дал администратор.") },
        confirmButton = { TextButton(onClick = { onResult(true) }) { Text("Подключиться", color = Palette.Sky) } },
        dismissButton = { TextButton(onClick = { onResult(false) }) { Text("Отмена", color = Palette.Muted) } },
        containerColor = Palette.BgBottom,
        titleContentColor = Palette.Text,
        textContentColor = Palette.Muted,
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

    AirBackground {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            WindMark(Modifier.size(96.dp))
            Spacer(Modifier.height(16.dp))
            Logo()
            Spacer(Modifier.height(8.dp))
            Text("Дыши свободно", color = Palette.Muted, fontSize = 14.sp)
            Spacer(Modifier.height(36.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field(username, { username = it }, "Логин")
                    Field(password, { password = it }, "Пароль", password = true)
                    AnimatedVisibility(editServer) {
                        Field(server, onServerChange, "Сервер (адрес из кабинета)", keyboard = KeyboardType.Uri)
                    }
                    if (error != null) Text(error, color = Palette.Error, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    val demo = Demo.matches(username, password)
                    GradientButton("Войти", enabled = username.isNotBlank() && password.isNotBlank() && (server.isNotBlank() || demo), loading = busy) {
                        onLogin(username, password)
                    }
                }
            }
            if (!editServer) {
                TextButton(onClick = { editServer = true }) { Text("Изменить сервер", color = Palette.Muted) }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { onLogin(Demo.LOGIN, Demo.LOGIN) }) {
                Text("Нет сервера? Посмотреть демо", color = Palette.Sky)
            }
        }
    }
}

/** Знак: три потока воздуха. */
@Composable
fun WindMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val stroke = Stroke(width = w * 0.07f, cap = StrokeCap.Round)
        val brush = Brush.horizontalGradient(listOf(Palette.Periwinkle, Palette.Sky, Palette.Mint))
        listOf(0.3f to 0.75f, 0.5f to 0.95f, 0.7f to 0.6f).forEachIndexed { i, (y, len) ->
            val x0 = w * 0.08f + i * w * 0.04f
            drawLine(brush, Offset(x0, size.height * y), Offset(x0 + w * len * 0.62f, size.height * y), stroke.width, StrokeCap.Round)
            drawArc(brush, -90f, 200f, false, Offset(x0 + w * len * 0.62f - w * 0.09f, size.height * y - w * 0.18f), Size(w * 0.18f, w * 0.18f), style = stroke)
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
) {
    AirBackground {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                WindMark(Modifier.size(28.dp))
                Spacer(Modifier.width(10.dp))
                Text("VOOZDUH", color = Palette.Text, fontWeight = FontWeight.Black, letterSpacing = 3.sp, fontSize = 18.sp)
                Spacer(Modifier.weight(1f))
                if (onAdmin != null) TextButton(onClick = onAdmin) { Text("Пользователи", color = Palette.Sky) }
                TextButton(onClick = onLogout) { Text("Выйти", color = Palette.Muted) }
            }

            Spacer(Modifier.weight(1f))
            val enabled = profile.active && status !is VpnStatus.Stopping
            PowerButton(status, enabled, onToggle)
            Spacer(Modifier.height(32.dp))
            StatusText(status, profile.active)
            Spacer(Modifier.weight(1f))

            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoRow("Аккаунт", profile.username)
                    InfoRow("Доступ до", profile.expiresAt?.let { formatDate(it) } ?: "бессрочно")
                    InfoRow("Протокол", "VLESS · Reality")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = Palette.Muted, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StatusText(status: VpnStatus, active: Boolean) {
    val (title, color) = when {
        !active -> "Доступ отключён" to Palette.Error
        status is VpnStatus.Connected -> "Защищено" to Palette.Mint
        status is VpnStatus.Connecting -> "Подключение…" to Palette.Sky
        status is VpnStatus.Stopping -> "Отключение…" to Palette.Muted
        else -> "Не подключено" to Palette.Text
    }
    val animated by animateColorAsState(color, tween(600), label = "statusColor")
    Text(title, color = animated, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    val sub = when {
        !active -> "Напиши администратору, чтобы продлить доступ"
        status is VpnStatus.Failed -> status.message
        status is VpnStatus.Connected -> null
        status is VpnStatus.Stopped -> "Нажми, чтобы подключиться"
        else -> " "
    }
    if (status is VpnStatus.Connected && active) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(status) {
            while (true) { now = System.currentTimeMillis(); delay(1000) }
        }
        Text(formatDuration(now - status.since), color = Palette.Muted, fontSize = 15.sp)
    } else if (sub != null) {
        Text(
            sub,
            color = if (status is VpnStatus.Failed && active) Palette.Error else Palette.Muted,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PowerButton(status: VpnStatus, enabled: Boolean, onClick: () -> Unit) {
    val connected = status is VpnStatus.Connected
    val connecting = status is VpnStatus.Connecting || status is VpnStatus.Stopping
    // бесконечные анимации создаются только когда нужны — в покое кадры не перерисовываются
    val pulse = if (connected) {
        rememberInfiniteTransition(label = "pulse")
            .animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Restart), label = "pulse").value
    } else 0f
    val spin = if (connecting) {
        rememberInfiniteTransition(label = "spin")
            .animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "spin").value
    } else 0f
    val glow by animateFloatAsState(if (connected) 1f else 0f, tween(700), label = "glow")

    Box(
        Modifier
            .size(240.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = size.minDimension / 2
            // волны при подключении
            if (glow > 0f) {
                for (k in 0..1) {
                    val p = (pulse + k * 0.5f) % 1f
                    drawCircle(Palette.Mint.copy(alpha = 0.35f * (1 - p) * glow), r * (0.62f + 0.38f * p), c, style = Stroke(2.dp.toPx()))
                }
                drawCircle(Brush.radialGradient(listOf(Palette.Sky.copy(alpha = 0.45f * glow), Color.Transparent), c, r), r, c)
            }
            // диск
            val disc = r * 0.62f
            drawCircle(
                Brush.radialGradient(
                    listOf(
                        lerp(Color(0x22FFFFFF), Palette.Sky, glow),
                        lerp(Color(0x0DFFFFFF), Palette.Periwinkle, glow),
                    ),
                    c, disc,
                ),
                disc, c,
            )
            // кольцо
            val ringR = disc + 10.dp.toPx()
            val ringStroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
            val tl = Offset(c.x - ringR, c.y - ringR)
            val sz = Size(ringR * 2, ringR * 2)
            if (connecting) {
                drawCircle(Palette.GlassBorder, ringR, c, style = Stroke(4.dp.toPx()))
                rotate(spin, c) {
                    drawArc(Brush.sweepGradient(listOf(Color.Transparent, Palette.Sky), c), 0f, 300f, false, tl, sz, style = ringStroke)
                }
            } else {
                drawCircle(
                    if (connected) Brush.sweepGradient(listOf(Palette.Mint, Palette.Sky, Palette.Mint), c)
                    else Brush.sweepGradient(listOf(Palette.GlassBorder, Palette.GlassBorder), c),
                    ringR, c, style = Stroke(4.dp.toPx()),
                )
            }
            // значок питания
            val iconColor = if (enabled) (if (connected) Palette.BgTop else Palette.Text) else Palette.Muted
            val ir = disc * 0.38f
            val s = Stroke(6.dp.toPx(), cap = StrokeCap.Round)
            drawArc(iconColor, -60f, 300f, false, Offset(c.x - ir, c.y - ir), Size(ir * 2, ir * 2), style = s)
            drawLine(iconColor, Offset(c.x, c.y - ir * 1.25f), Offset(c.x, c.y - ir * 0.2f), s.width, StrokeCap.Round)
        }
    }
}

private fun lerp(a: Color, b: Color, f: Float) = Color(
    red = a.red + (b.red - a.red) * f,
    green = a.green + (b.green - a.green) * f,
    blue = a.blue + (b.blue - a.blue) * f,
    alpha = a.alpha + (b.alpha - a.alpha) * f,
)

internal fun formatDate(unix: Long): String =
    SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(unix * 1000))

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}
