package com.voozduh.vpn.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voozduh.vpn.Demo
import com.voozduh.vpn.LimitDevice
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Вход: плакат «ВХОД — ДЛЯ СВОИХ!» на скотче, слои расходятся от наклона. Форма — лист бумаги внизу.
 * Ошибка входа — штамп «ОТКАЗАНО» / «НЕТ СВЯЗИ»; все места устройств заняты ([limit]) — окно «МЕСТ НЕТ».
 */
@Composable
fun LoginScreen(
    server: String,
    onServerChange: (String) -> Unit,
    busy: Boolean,
    error: String?,
    onLogin: (String, String) -> Unit,
    limit: List<LimitDevice> = emptyList(),
    onLimitDismiss: () -> Unit = {},
) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var editServer by rememberSaveable { mutableStateOf(server.isBlank()) }
    val tiltState = remember { Tilt() }
    val tilt = rememberTiltValue(tiltState)
    val drop = remember { Animatable(-1.2f) }
    LaunchedEffect(Unit) { drop.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 160f)) }
    val canLogin = username.isNotBlank() && password.isNotBlank() && (server.isNotBlank() || Demo.matches(username, password)) && !busy
    val submit = { if (canLogin) onLogin(username, password) }

    Box(Modifier.fillMaxSize().background(Palette.Room).tiltInput(tiltState)) {
        Canvas(Modifier.fillMaxSize()) { texture(Tex.wall) }
        BoxWithConstraints(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(start = 16.dp, end = 16.dp, top = 56.dp, bottom = 16.dp)
                .graphicsLayer { translationY = drop.value * size.height; rotationZ = drop.value * -6f },
        ) {
            val h = maxHeight
            // плакат
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    rotationY = tilt.x * 6f; rotationX = -tilt.y * 4f; cameraDistance = 16f * density
                }.clip(TornShape),
            ) {
                Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = -tilt.x * 3.dp.toPx(); translationY = -tilt.y * 3.dp.toPx(); scaleX = 1.08f; scaleY = 1.08f }) {
                    posterRays(Offset(size.width * .64f, size.height * .24f), size.height * 1.4f)
                }
                Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = -tilt.x * 7.dp.toPx(); translationY = -tilt.y * 5.dp.toPx() }) {
                    posterSun(Offset(size.width * .64f, size.height * .24f), size.width * .2f)
                }
                Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = -tilt.x * 12.dp.toPx(); translationY = -tilt.y * 8.dp.toPx(); scaleX = 1.1f }) {
                    skyline(size.height * .52f)
                }
                Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = -tilt.x * 18.dp.toPx(); translationY = -tilt.y * 11.dp.toPx() }) {
                    tower(Offset(size.width * .64f, size.height * .14f), size.height * .40f)
                }
                Ribbon(Modifier.offset(y = h * 0.36f).graphicsLayer { translationX = -tilt.x * 24.dp.toPx(); translationY = -tilt.y * 14.dp.toPx() })
                Column(
                    Modifier.offset(26.dp, 30.dp).rotate(-8f).graphicsLayer { translationX = -tilt.x * 30.dp.toPx(); translationY = -tilt.y * 16.dp.toPx() },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Slogan("ВХОД —", Palette.Red, Palette.Dark)
                    Slogan("ДЛЯ СВОИХ!", Palette.Dark, Palette.Red, Modifier.padding(start = 22.dp))
                }
            }
            Tape(Modifier.offset((-8).dp, (-10).dp), -28f)
            Tape(Modifier.align(Alignment.TopEnd).offset(8.dp, (-10).dp), 26f)

            // форма
            Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 6.dp, vertical = 10.dp).widthIn(max = 420.dp).fillMaxWidth()) {
                LoginForm(username, { username = it }, password, { password = it }, server, onServerChange, editServer, { editServer = true },
                    busy, canLogin, error.takeIf { limit.isEmpty() }, submit)
            }
        }
        Row(Modifier.safeDrawingPadding().padding(horizontal = 18.dp, vertical = 14.dp)) { Heavy("ВОЗДУХ", 20.sp, Color.White) }
        DropPlate(limit.isNotEmpty(), onDismiss = onLimitDismiss) { LimitPlate(limit, onLimitDismiss) }
    }
}

@Composable
private fun Slogan(text: String, bg: Color, shadow: Color, modifier: Modifier = Modifier) =
    Box(modifier) {
        Box(Modifier.matchParentSize().offset(4.dp, 4.dp).background(shadow))
        Box(Modifier.background(bg).padding(horizontal = 10.dp, vertical = 5.dp)) { Heavy(text, 28.sp, Palette.Sun, lines = 1) }
    }

/** Красная лента с бегущей надписью. */
@Composable
private fun Ribbon(modifier: Modifier) {
    val loop = rememberInfiniteTransition(label = "ribbon")
    val x by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "x")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = maxWidth
        Box(modifier.offset(x = -w * 0.3f).requiredWidth(w * 1.6f).height(38.dp).rotate(-22f)) {
            Box(Modifier.matchParentSize().offset(y = 5.dp).background(Color(0xFF6E1410)))
            Box(Modifier.matchParentSize().background(Palette.Red).clipToBounds(), contentAlignment = Alignment.CenterStart) {
                Heavy("ВОЗДУХ · СВЯЗЬ ДЛЯ СВОИХ · ".repeat(8), 16.sp, Palette.Sun, lines = 1,
                    modifier = Modifier.requiredWidth(w * 6f).graphicsLayer { translationX = -x * w.toPx() * 1.5f })
            }
        }
    }
}

/** Силуэт города. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.skyline(base: Float) {
    val u = size.width / 296f
    val p = Path().apply {
        moveTo(0f, base + 60 * u)
        val pts = listOf(0 to 10, 26 to 10, 26 to -18, 52 to -18, 52 to 18, 70 to 18, 70 to -36, 96 to -36, 96 to 26, 124 to 26, 124 to -2,
            150 to -2, 150 to 36, 190 to 36, 190 to -18, 214 to -18, 214 to 18, 296 to 18)
        pts.forEach { (x, y) -> lineTo(x * u, base + y * u) }
        lineTo(size.width, base + 60 * u); close()
    }
    drawPath(p, Palette.Teal.copy(alpha = 0.85f))
}

/** Радиобашня-решётка (как у Шухова). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.tower(top: Offset, height: Float) {
    val ink = Palette.Dark
    val tw = height * 0.07f; val bw = height * 0.30f
    val l0 = Offset(top.x - tw, top.y); val r0 = Offset(top.x + tw, top.y)
    val l1 = Offset(top.x - bw, top.y + height); val r1 = Offset(top.x + bw, top.y + height)
    val s = Stroke(3.dp.toPx())
    drawPath(Path().apply { moveTo(l0.x, l0.y); lineTo(r0.x, r0.y); lineTo(r1.x, r1.y); lineTo(l1.x, l1.y); close() }, ink, style = s)
    drawLine(ink, l0, Offset(r1.x - bw * .1f, r1.y - height * .15f), 2.dp.toPx())
    drawLine(ink, r0, Offset(l1.x + bw * .1f, l1.y - height * .15f), 2.dp.toPx())
    for (i in 1..4) {
        val t = i / 5f
        drawLine(ink, Offset(l0.x + (l1.x - l0.x) * t, top.y + height * t), Offset(r0.x + (r1.x - r0.x) * t, top.y + height * t), 2.dp.toPx())
    }
    drawRect(Palette.Red, Offset(top.x - 6.dp.toPx(), top.y - 12.dp.toPx()), androidx.compose.ui.geometry.Size(12.dp.toPx(), 12.dp.toPx()))
    drawLine(ink, Offset(top.x, top.y - 12.dp.toPx()), Offset(top.x, top.y - 36.dp.toPx()), 3.dp.toPx())
}

@Composable
private fun LoginForm(
    username: String, onUser: (String) -> Unit, password: String, onPass: (String) -> Unit,
    server: String, onServer: (String) -> Unit, editServer: Boolean, onEditServer: () -> Unit,
    busy: Boolean, canLogin: Boolean, error: String?, submit: () -> Unit,
) {
    val shake = remember { Animatable(0f) }
    LaunchedEffect(error) {
        if (error != null) for (v in listOf(-8f, 8f, -5f, 3f, 0f)) shake.animateTo(v, tween(60))
    }
    Box(Modifier.graphicsLayer { translationX = shake.value.dp.toPx() }) {
        PaperSheet(Modifier.fillMaxWidth(), shadowColor = Palette.Dark, tilt = -1.5f) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PosterField("ЛОГИН", username, onUser, KeyboardType.Text, ImeAction.Next)
                PosterField("ПАРОЛЬ", password, onPass, KeyboardType.Password, ImeAction.Done, secret = true, onDone = submit)
                if (editServer) PosterField("СЕРВЕР (АДРЕС ИЗ КАБИНЕТА)", server, onServer, KeyboardType.Uri, ImeAction.Done, onDone = submit)
                if (error != null) Plain(error, 12.sp, Palette.Red, bold = true)
                BlockButton(if (busy) "ВХОЖУ…" else "ВОЙТИ →", submit, Modifier.padding(top = 4.dp), bg = Palette.Red, shadow = Palette.Dark,
                    height = 52.dp, size = 20.sp, enabled = canLogin || busy, fill = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SupportLine("Нет доступа? Пиши ")
                    Spacer(Modifier.weight(1f))
                    if (!editServer) Plain("сервер", 11.sp, Palette.Muted, Modifier.clickable(onClick = onEditServer).padding(4.dp), bold = true)
                }
            }
        }
        if (error != null) {
            val stamp = remember(error) { Animatable(2.4f) }
            LaunchedEffect(error) { stamp.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f)) }
            Box(Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = (-26).dp).graphicsLayer {
                scaleX = stamp.value; scaleY = stamp.value; rotationZ = -12f; alpha = (2.4f - stamp.value) / 1.4f
            }.background(Color(0xDDF3EAD6))) {
                Stamp(if (error.contains("связ", ignoreCase = true) || error.contains("адрес", true)) "НЕТ СВЯЗИ" else "ОТКАЗАНО")
            }
        }
    }
}

@Composable
private fun PosterField(label: String, value: String, onChange: (String) -> Unit, type: KeyboardType, ime: ImeAction,
                        secret: Boolean = false, onDone: () -> Unit = {}) {
    var show by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(label, Palette.Dark, Palette.Sun, 11.sp)
        Row(Modifier.fillMaxWidth().background(Color(0xFFFFFAF0)).border(3.dp, Palette.Dark).padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value, onChange, Modifier.weight(1f), singleLine = true,
                textStyle = TextStyle(color = Palette.Dark, fontFamily = Fonts.Body, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp),
                cursorBrush = SolidColor(Palette.Red),
                visualTransformation = if (secret && !show) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ime),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
            )
            if (secret) Plain(if (show) "скрыть" else "показать", 11.sp, Palette.Muted, Modifier.clickable { show = !show }.padding(start = 8.dp), bold = true)
        }
    }
}

/** «МЕСТ НЕТ»: все места устройств заняты, список занятых. */
@Composable
private fun LimitPlate(devices: List<LimitDevice>, onOk: () -> Unit) {
    PaperSheet(Modifier.fillMaxWidth(), shadowColor = Palette.Red, tilt = 1.5f) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.rotate(-6f)) { Stamp("МЕСТ НЕТ", textSize = 26.sp) }
            Plain("На твоём аккаунте уже заняты все места для устройств:", 13.sp)
            Column {
                devices.forEach { d ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Plain(d.name, 14.sp, bold = true, modifier = Modifier.weight(1f))
                        Heavy(formatSeen(d.lastSeen), 12.sp, Palette.Red, lines = 1)
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp).background(Palette.Dark))
                }
            }
            Plain("Чтобы войти здесь, попроси отключить одно устройство или добавить место.", 13.sp)
            BlockButton("ПОНЯТНО", onOk, bg = Palette.Dark, shadow = Palette.Red, height = 50.dp, size = 16.sp, fill = true)
            SupportLine()
        }
    }
}

internal fun formatSeen(unix: Long): String {
    if (unix <= 0) return ""
    val then = Calendar.getInstance().apply { timeInMillis = unix * 1000 }
    val now = Calendar.getInstance()
    val sameDay = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    now.add(Calendar.DAY_OF_YEAR, -1)
    val yesterday = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay -> "сегодня"
        yesterday -> "вчера"
        else -> SimpleDateFormat("dd.MM", Locale.getDefault()).format(Date(unix * 1000))
    }
}
