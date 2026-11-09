package com.voozduh.vpn.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.sp
import com.voozduh.vpn.AppVersion
import com.voozduh.vpn.Profile
import com.voozduh.vpn.VpnStatus
import kotlinx.coroutines.delay

/**
 * Главный экран: комната со шкафом. Шкаф — кнопка VPN; меню — лоток; выход — через табличку «Точно выйти?».
 * [revoked] не null — доступ отозван (сменили пароль/ключи, устройство отключили): табличка «ДОСТУП ЗАКРЫТ».
 */
@Composable
fun HomeScreen(
    profile: Profile,
    status: VpnStatus,
    onToggle: () -> Unit,
    onLogout: () -> Unit,
    onAdmin: (() -> Unit)? = null,
    update: AppVersion? = null,
    updateProgress: Float? = null,
    updateError: String? = null,
    onUpdate: () -> Unit = {},
    version: String = "",
    onCheckUpdate: () -> Unit = {},
    updateNote: String? = null,
    onNoteShown: () -> Unit = {},
    revoked: String? = null,
    onRefresh: () -> Unit = {},
) {
    val closed = revoked != null || !profile.active
    val state = when {
        closed -> Machine.Closed
        status is VpnStatus.Connected -> Machine.On
        status is VpnStatus.Connecting -> Machine.Wait
        status is VpnStatus.Stopping -> Machine.Stopping
        status is VpnStatus.Failed -> Machine.Dead
        else -> Machine.Off
    }
    var menu by rememberSaveable { mutableStateOf(false) }
    var askLogout by rememberSaveable { mutableStateOf(false) }
    val tiltState = remember { Tilt() }
    val tilt = rememberTiltValue(tiltState, active = state != Machine.On)

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state) { while (state == Machine.On) { now = System.currentTimeMillis(); delay(1000) } }
    val since = (status as? VpnStatus.Connected)?.since ?: now
    val elapsed = (now - since).coerceAtLeast(0)

    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.Room).tiltInput(tiltState)) {
        val floorY = maxHeight * 0.80f
        val dim by animateFloatAsState(if (state == Machine.Dead || state == Machine.Closed) 0.35f else 1f, tween(600), label = "dim")
        Room(tilt, floorY, dim)

        val scale = kotlin.math.min((floorY - 120.dp) / CAB_H.dp, maxWidth * 0.80f / CAB_W.dp).coerceIn(0.55f, 1.6f)
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = floorY - (CAB_H - 14).dp * scale).size(CAB_W.dp * scale, CAB_H.dp * scale)
                .drawBehind { cabinetShadows(tilt) },
            contentAlignment = Alignment.Center,
        ) {
            Cabinet(state, tilt, (elapsed / 60000).toInt(), onTap = onToggle, onOff = onToggle,
                modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale })
        }
        // свет из окна поверх сцены
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.linearGradient(listOf(Color(0x40FFF1D0), Color(0x18FFF1D0), Color.Transparent), Offset.Zero, Offset(size.width * .7f, size.height * .45f)), alpha = dim)
            drawCircle(Brush.radialGradient(listOf(Color(0x45FFF3D8), Color.Transparent), Offset(size.width * .1f, 0f), size.width * .8f), size.width * .8f, Offset(size.width * .1f, 0f), alpha = dim)
        }

        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Heavy("ВОЗДУХ", 20.sp, Color.White)
                Spacer(Modifier.weight(1f))
                if (!closed) Box {
                    BlockButton("МЕНЮ", { menu = true }, height = 34.dp, size = 12.sp)
                    if (update != null) Box(Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(12.dp).clip(CircleShape)
                        .background(Palette.PaperLight).border(3.dp, Palette.Red, CircleShape))
                }
            }
            AnimatedVisibility(update != null && !closed, enter = slideInVertically(spring(dampingRatio = 0.6f)) { -it * 2 } + fadeIn(),
                exit = slideOutVertically { -it * 2 } + fadeOut()) {
                if (update != null) UpdateSheet(update, updateProgress, updateError, onUpdate)
            }
            Spacer(Modifier.weight(1f))
            StatusBar(state, status, elapsed, onToggle)
        }

        Toast(updateNote, onNoteShown)
        Tray(menu, onClose = { menu = false }, profile = profile, version = version, update = update, onUpdate = { menu = false; onUpdate() },
            onCheckUpdate = onCheckUpdate, onAdmin = onAdmin?.let { a -> { menu = false; a() } }, onLogout = { menu = false; askLogout = true })
        DropPlate(askLogout, onDismiss = { askLogout = false }) {
            ConfirmLogout(onStay = { askLogout = false }, onLeave = { askLogout = false; onLogout() })
        }
        DropPlate(closed, onDismiss = null) {
            ClosedPlate(revoked, profile, onRelogin = onLogout, onRefresh = onRefresh)
        }
    }
}

/** Стена, пол, плакат на стене; [dim] — свет тускнеет, когда шкаф «умер» или доступ закрыт. */
@Composable
private fun Room(tilt: Offset, floorY: androidx.compose.ui.unit.Dp, dim: Float) {
    Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = -tilt.x * 4.dp.toPx(); translationY = -tilt.y * 3.dp.toPx(); scaleX = 1.06f; scaleY = 1.06f }) {
        texture(Tex.wall)
        drawRect(Color.Black, alpha = (1 - dim) * 0.5f)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // плакат на стене (тот же, что на входе)
        Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = 84.dp).graphicsLayer {
            translationX = -tilt.x * 7.dp.toPx(); translationY = -tilt.y * 5.dp.toPx(); rotationZ = 3f; alpha = 0.92f * (0.6f + 0.4f * dim)
        }.size(150.dp, 200.dp)) {
            Canvas(Modifier.fillMaxSize()) { posterRays(Offset(size.width * .63f, size.height * .37f), size.width * 2f); posterSun(Offset(size.width * .63f, size.height * .37f), size.width * .23f)
                rotateBand(size.height * .72f, size.width * .2f) }
            Label("СВЯЗЬ —", size = 13.sp, modifier = Modifier.offset(8.dp, 12.dp))
        }
        Canvas(Modifier.fillMaxSize()) {
            val y = floorY.toPx()
            drawRect(Brush.verticalGradient(listOf(Color(0xFF3A332C), Color(0xFF1D1915)), y, size.height), Offset(0f, y), Size(size.width, size.height - y))
            drawRect(Color(0xFF5A5248), Offset(0f, y), Size(size.width, 3.dp.toPx()))
            drawRect(Color.Black, Offset(0f, y), Size(size.width, size.height - y), alpha = (1 - dim) * 0.4f)
        }
    }
}

/** Тень шкафа на стену (свет слева сверху → тень вправо-назад) и на пол. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.cabinetShadows(tilt: Offset) {
    val w = size.width; val h = size.height
    val dx = w * 0.32f + tilt.x * 6.dp.toPx()
    for (i in 0..3) {
        val g = i * 5.dp.toPx()
        val p = Path().apply {
            moveTo(w * .1f + dx * .2f - g, h * .96f)
            lineTo(w * .1f + dx - g, h * .28f)
            quadraticBezierTo(w * .5f + dx, h * .02f - g, w * .9f + dx + g, h * .28f)
            lineTo(w * .9f + dx * .2f + g, h * .96f)
            close()
        }
        drawPath(p, Color.Black.copy(alpha = 0.16f))
    }
    drawOval(Brush.radialGradient(listOf(Color(0xCC000000), Color.Transparent), Offset(w / 2, h * .98f), w * .55f),
        Offset(w * .02f, h * .93f), Size(w * .96f, h * .1f))
}

/** Лучи плаката из точки [c]. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.posterRays(c: Offset, r: Float) {
    drawRect(Palette.Ochre)
    val n = 36
    for (i in 0 until n step 2) {
        val a1 = Math.toRadians(i * 360.0 / n); val a2 = Math.toRadians((i + 1) * 360.0 / n)
        drawPath(Path().apply {
            moveTo(c.x, c.y)
            lineTo(c.x + (Math.cos(a1) * r).toFloat(), c.y + (Math.sin(a1) * r).toFloat())
            lineTo(c.x + (Math.cos(a2) * r).toFloat(), c.y + (Math.sin(a2) * r).toFloat())
            close()
        }, Palette.OchreLight)
    }
    texture(Tex.paper, 0.35f)
}

/** Солнце плаката: кремовый круг в красном кольце. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.posterSun(c: Offset, r: Float, glow: Float = 0f) {
    if (glow > 0f) drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF3C8).copy(alpha = 0.7f * glow), Color.Transparent), c, r * 1.8f), r * 1.8f, c)
    drawCircle(Palette.Sun, r * 1.22f, c)
    drawCircle(Palette.Red, r * 1.13f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.13f))
    drawCircle(Palette.Sun, r, c)
}

/** Красная лента по диагонали. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.rotateBand(cy: Float, h: Float, angle: Float = -22f) {
    rotate(angle, Offset(size.width / 2, cy)) {
        drawRect(Color(0xFF6E1410), Offset(-size.width, cy - h / 2 + h * .14f), Size(size.width * 3, h))
        drawRect(Palette.Red, Offset(-size.width, cy - h / 2), Size(size.width * 3, h))
    }
}

/** Низ экрана: «ПОДКЛЮЧИТЬ ▶» (понятно, куда жать) или состояние. */
@Composable
private fun StatusBar(state: Machine, status: VpnStatus, elapsed: Long, onToggle: () -> Unit) {
    val loop = rememberInfiniteTransition(label = "status")
    val nudge by loop.animateFloat(0f, -3f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "nudge")
    val flick by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "flick")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (status is VpnStatus.Failed && state == Machine.Dead) Plain(status.message, 12.sp, Color(0xFFE8DCD0))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            when (state) {
                Machine.Off -> BlockButton("ПОДКЛЮЧИТЬ ▶", onToggle, Modifier.offset(y = nudge.dp), height = 46.dp)
                Machine.Wait -> Label("ШКАФ ДУМАЕТ…", Color(0xFF111111))
                Machine.Stopping -> Label("ЗАКРЫВАЮ…", Color(0xFF111111))
                Machine.On -> {
                    Label("ПОДКЛЮЧЕНО")
                    Spacer(Modifier.weight(1f))
                    Heavy(formatDuration(elapsed), 14.sp, Color.White)
                }
                Machine.Dead -> {
                    Box(Modifier.graphicsLayer { alpha = if (flick < 0.5f) 1f else 0.55f }) { Label("НЕТ СВЯЗИ", Color(0xFF111111), Color(0xFFFF6A5A)) }
                    Spacer(Modifier.weight(1f))
                    BlockButton("ПНУТЬ ШКАФ", onToggle, bg = Palette.PaperLight, fg = Palette.Dark, shadow = Palette.Red, height = 38.dp, size = 12.sp)
                }
                Machine.Closed -> Unit
            }
        }
    }
}

/** Листок «Вышла версия …» сверху; во время скачивания — полоска. */
@Composable
private fun UpdateSheet(v: AppVersion, progress: Float?, error: String?, onUpdate: () -> Unit) {
    PaperSheet(Modifier.padding(top = 12.dp).fillMaxWidth(), tilt = -1f) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Heavy(if (progress == null) "ВЫШЛА ВЕРСИЯ ${v.name}" else "СКАЧИВАЮ… ${(progress * 100).toInt()}%", 14.sp, Palette.Red)
                Plain(error ?: if (progress == null) "Новая версия приложения" else "Можно пользоваться, VPN не отключится", 11.sp,
                    if (error != null) Palette.Red else Palette.Dark)
                if (progress != null) Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(6.dp).background(Color(0x2226231E))) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(6.dp).background(Palette.Red))
                }
            }
            if (progress == null) BlockButton("ОБНОВИТЬ", onUpdate, Modifier.padding(start = 10.dp), bg = Palette.Dark, shadow = Palette.Red,
                height = 36.dp, size = 12.sp)
        }
    }
}

/** Короткое сообщение сверху («У тебя последняя версия ✓»). */
@Composable
private fun Toast(text: String?, onShown: () -> Unit) {
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    LaunchedEffect(text) { if (text != null) { delay(2200); onShown() } }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 64.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(text != null, enter = slideInVertically(spring(dampingRatio = 0.6f)) { -it * 3 }, exit = slideOutVertically { -it * 3 }) {
            Box(Modifier.background(Palette.Dark).padding(horizontal = 12.dp, vertical = 9.dp)) { Heavy(last, 13.sp, Color.White) }
        }
    }
}

/** Лоток-меню: выезжает из арки шкафа. */
@Composable
private fun Tray(
    open: Boolean, onClose: () -> Unit, profile: Profile, version: String, update: AppVersion?,
    onUpdate: () -> Unit, onCheckUpdate: () -> Unit, onAdmin: (() -> Unit)?, onLogout: () -> Unit,
) {
    AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose))
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 14.dp, vertical = 70.dp), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(open,
            enter = scaleIn(spring(dampingRatio = 0.6f, stiffness = 300f), initialScale = 0.2f, transformOrigin = TransformOrigin(0.5f, 0f)) + fadeIn(),
            exit = scaleOut(tween(180), targetScale = 0.2f, transformOrigin = TransformOrigin(0.5f, 0f)) + fadeOut(tween(180))) {
            val uri = LocalUriHandler.current
            Column(
                Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(4.dp, 4.dp, 10.dp, 10.dp))
                    .border(4.dp, Palette.Chrome, RoundedCornerShape(4.dp, 4.dp, 10.dp, 10.dp))
                    .drawBehind { texture(Tex.cream) }.padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Heavy("ЛОТОК · МЕНЮ", 12.sp, Color(0xFF7A1810))
                TrayRow("Аккаунт", profile.username)
                TrayRow("Доступ до", profile.expiresAt?.let { formatDate(it) } ?: "бессрочно")
                TrayRow("Трафик за месяц", formatBytes(profile.trafficMonth) + (profile.monthlyGb?.let { " из $it ГБ" } ?: ""))
                TrayRow("Обновление", if (update != null) "v$version → v${update.name}" else "v$version ✓") {
                    BlockButton(if (update != null) "ОБНОВИТЬ" else "ПРОВЕРИТЬ", if (update != null) onUpdate else onCheckUpdate,
                        Modifier.padding(start = 8.dp), height = 28.dp, size = 11.sp, shadow = Palette.Dark)
                }
                TrayRow("Поддержка", "@$SUPPORT_TELEGRAM", Modifier.clickable { runCatching { uri.openUri("https://t.me/$SUPPORT_TELEGRAM") } })
                if (onAdmin != null) TrayRow("Пользователи", "открыть →", Modifier.clickable(onClick = onAdmin))
                BlockButton("ВЫЙТИ ИЗ АККАУНТА →", onLogout, Modifier.padding(top = 10.dp), bg = Palette.Dark, shadow = Palette.Red, height = 42.dp,
                    size = 13.sp, fill = true)
            }
        }
    }
}

@Composable
private fun TrayRow(label: String, value: String, modifier: Modifier = Modifier, extra: (@Composable () -> Unit)? = null) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Plain(label, 15.sp, bold = true)
            Spacer(Modifier.weight(1f))
            Heavy(value, 13.sp, Palette.Red, lines = 1)
            extra?.invoke()
        }
        Canvas(Modifier.fillMaxWidth().height(1.dp)) {
            var x = 0f
            while (x < size.width) { drawRect(Color(0xFF8A826E), Offset(x, 0f), Size(4.dp.toPx(), size.height)); x += 7.dp.toPx() }
        }
    }
}

/** Эмалевая табличка «Точно выйти?». */
@Composable
private fun ConfirmLogout(onStay: () -> Unit, onLeave: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).border(5.dp, Palette.Chrome, shape)
        .drawBehind { texture(Tex.enamel); drawRect(Brush.verticalGradient(0.7f to Color.Transparent, 1f to Color(0x66000000))) }
        .padding(horizontal = 20.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heavy("ТОЧНО\nВЫЙТИ?", 32.sp, Color.White)
        Plain("Шкаф закроется, VPN отключится. Войти снова можно по логину и паролю.", 13.sp, Color(0xFFFFE4DC))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
            BlockButton("ОСТАТЬСЯ", onStay, Modifier.weight(1f), bg = Palette.PaperLight, fg = Palette.Dark, height = 54.dp, fill = true)
            BlockButton("ВЫЙТИ", onLeave, Modifier.weight(1f), bg = Palette.Dark, height = 54.dp, fill = true)
        }
    }
}

/** Бумажная табличка с красным крестом «ДОСТУП ЗАКРЫТ». */
@Composable
private fun ClosedPlate(revoked: String?, profile: Profile, onRelogin: () -> Unit, onRefresh: () -> Unit) {
    PaperSheet(Modifier.fillMaxWidth(), shadowColor = Color.Black, tilt = -1.5f) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.size(92.dp)) {
                val s = 16.dp.toPx()
                listOf(45f, -45f).forEach { a ->
                    rotate(a) {
                        drawRect(Palette.Dark, Offset(-8.dp.toPx() + 3.dp.toPx(), size.height / 2 - s / 2 + 3.dp.toPx()), Size(size.width + 16.dp.toPx(), s))
                        drawRect(Palette.Red, Offset(-8.dp.toPx(), size.height / 2 - s / 2), Size(size.width + 16.dp.toPx(), s))
                    }
                }
            }
            Heavy("ДОСТУП\nЗАКРЫТ", 34.sp, Palette.Red, align = TextAlign.Center)
            val text = when {
                revoked != null -> "Пароль или ключи сменили в админке, либо это устройство отключили. Войди заново с новым паролем."
                profile.reason == "quota" -> "Трафик на этот месяц закончился. Доступ вернётся 1-го числа."
                else -> "Доступ выключен или закончился срок. Напиши администратору."
            }
            Plain(text, 13.sp, align = TextAlign.Center)
            if (revoked != null) BlockButton("ВОЙТИ ЗАНОВО →", onRelogin, bg = Palette.Dark, height = 50.dp, size = 16.sp, fill = true)
            else {
                BlockButton("ПРОВЕРИТЬ СНОВА", onRefresh, bg = Palette.Dark, height = 50.dp, size = 16.sp, fill = true)
                Plain("Выйти из аккаунта", 12.sp, Palette.Muted, Modifier.clickable(onClick = onRelogin).padding(4.dp), bold = true)
            }
            SupportLine("Не знаешь, что делать? Пиши ")
        }
    }
}
