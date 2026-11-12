package com.voozduh.vpn.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** Что показывает шкаф. */
enum class Machine { Off, Wait, On, Stopping, Dead, Closed }

/**
 * Кадры 3D-рендера шкафа (design/cabinet3d): комната целиком + вырезки для анимации.
 * Координаты — в пикселях кадра 810×1755 (anchors.json).
 */
internal object Cab {
    const val W = 810f
    const val H = 1755f
    val CROP = IntOffset(24, 597)          // вырезки open_* и dead_*
    val GEARS = IntOffset(219, 790)        // вырезки gears_*
    val OPEN = listOf("open_008", "open_020", "open_034", "open_048", "open_062", "open_076", "open_090", "open_102", "open_112")
    const val LAMP = "open_112_lamp"
    val GEAR = (1..7).map { "gears_$it" }
    val DEAD = listOf("dead_012", "dead_015", "dead_018", "dead_021", "dead_024")
    val SCREEN = Offset(290.8f, 882f); val SCREEN_SIZE = Size(91.4f, 64.3f)
    val NEEDLE = Offset(513.1f, 904.4f); const val NEEDLE_LEN = 36.7f
    val PUSK = Offset(483.4f, 1184.3f); const val PUSK_R = 26f
    val NIXIE = listOf(Offset(297.2f, 1085.3f), Offset(344.3f, 1085.3f))
    val OFF = Offset(508.1f, 1071.7f); const val OFF_R = 30f
    val SMOKE = Offset(405f, 756f)
    val SIGN = Offset(523f, 1279f)

    /** Загруженные кадры; в тестах [sync] — грузить сразу, без фона. */
    val frames = mutableStateMapOf<String, ImageBitmap>()
    var sync = false

    fun loadNow(names: List<String>, lowColor: Boolean = false) {
        for (n in names) if (n !in frames) decodeFrame(n, lowColor)?.let { frames[n] = it }
    }

    suspend fun load(names: List<String>, lowColor: Boolean = false) {
        if (sync) return loadNow(names, lowColor)
        for (n in names) if (n !in frames) {
            val img = withContext(Dispatchers.IO) { decodeFrame(n, lowColor) }
            if (img != null) frames[n] = img
        }
    }

    fun has(names: List<String>) = names.all { it in frames }
}

/**
 * Комната со шкафом — кадры 3D-рендера; поверх код рисует глаза на экране, стрелку прибора, кольцо у «ПУСК»,
 * цифры в лампах, дым и табличку. Нажатие на сцену — подключить (когда выключен или «умер»), красная «ОТКЛ» внутри — отключить.
 */
@Composable
internal fun CabinetScene(state: Machine, minutes: Int, onTap: () -> Unit, onOff: () -> Unit) {
    val on = state == Machine.On
    val dead = state == Machine.Dead
    remember { Cab.loadNow(listOf("base")) }
    // кадры дверей грузятся, как только началось подключение; «нет связи» — при первой ошибке
    LaunchedEffect(state == Machine.Wait || on) {
        if (state == Machine.Wait || on) { Cab.load(listOf("open_112", Cab.LAMP) + Cab.GEAR); Cab.load(Cab.OPEN, lowColor = true) }
    }
    LaunchedEffect(dead) { if (dead) Cab.load(Cab.DEAD, lowColor = true) }
    val canOpen = on && Cab.has(Cab.OPEN + Cab.LAMP)

    val open = remember { Animatable(0f) }
    LaunchedEffect(canOpen) {
        val target = if (canOpen) 1f else 0f
        open.animateTo(target, tween(if (canOpen) 750 else 520, easing = LinearEasing))
    }
    val lamp by animateFloatAsState(if (canOpen && open.value >= 1f) 1f else 0f, tween(if (canOpen) 700 else 200), label = "lamp")
    val deadA by animateFloatAsState(if (dead && Cab.has(Cab.DEAD)) 1f else 0f, tween(500), label = "dead")
    val dim by animateFloatAsState(when (state) { Machine.Dead -> 0.38f; Machine.Closed -> 0.6f; else -> 0f }, tween(700), label = "dim")
    val needle by animateFloatAsState(
        when (state) { Machine.Wait -> -8f; Machine.On -> 46f; Machine.Dead, Machine.Closed -> -70f; else -> -66f },
        spring(dampingRatio = 0.4f, stiffness = 60f), label = "needle",
    )
    val loop = rememberInfiniteTransition(label = "cab")
    val beat by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "beat")
    val gearT by loop.animateFloat(0f, 8f, infiniteRepeatable(tween(680, easing = LinearEasing)), label = "gear")
    val creak by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(2800), RepeatMode.Reverse), label = "creak")
    val look by loop.animateFloat(-1f, 1f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "look")
    val measurer = rememberTextMeasurer()
    val digits = "%02d".format(minutes.coerceIn(0, 99))

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF14110F))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                enabled = state == Machine.Off || dead, onClick = onTap),
    ) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }; val hPx = with(density) { maxHeight.toPx() }
        // кадр занимает всю высоту; узкий экран обрезает бока, широкое окно оставляет тёмные поля
        val k = maxOf(hPx / Cab.H, minOf(wPx / Cab.W, hPx / Cab.H * 1.25f))
        val ox = (wPx - Cab.W * k) / 2; val oy = (hPx - Cab.H * k) / 2

        Canvas(Modifier.fillMaxSize()) {
            withTransform({ translate(ox, oy); scale(k, k, Offset.Zero) }) {
                fun put(name: String, at: IntOffset, alpha: Float = 1f) {
                    Cab.frames[name]?.let { drawImage(it, dstOffset = at, alpha = alpha) }
                }
                put("base", IntOffset.Zero)
                if (deadA > 0f) {
                    val f = creak * (Cab.DEAD.size - 1); val i = f.toInt().coerceAtMost(Cab.DEAD.size - 1)
                    put(Cab.DEAD[i], Cab.CROP, deadA)
                    if (i + 1 < Cab.DEAD.size) put(Cab.DEAD[i + 1], Cab.CROP, deadA * (f - i))
                }
                val opened = open.value > 0.05f
                if (open.value > 0f) {
                    val i = (open.value * Cab.OPEN.size).roundToInt().coerceIn(1, Cab.OPEN.size)
                    put(Cab.OPEN[i - 1], Cab.CROP)
                    if (lamp > 0f) {
                        put(Cab.LAMP, Cab.CROP, lamp)
                        val g = gearT.toInt() % 8
                        if (lamp >= 1f && g > 0) put(Cab.GEAR[g - 1], Cab.GEARS)
                    }
                }
                if (!opened) {
                    eyes(state, look, beat)
                    rotate(needle + if (dead && beat in 0.8f..0.86f) 22f else 0f, Cab.NEEDLE) {
                        drawLine(Color(0x55000000), Cab.NEEDLE + Offset(1.5f, 1.5f), Cab.NEEDLE + Offset(1.5f, 1.5f - Cab.NEEDLE_LEN), 3f, StrokeCap.Round)
                        drawLine(Palette.Red, Cab.NEEDLE, Cab.NEEDLE - Offset(0f, Cab.NEEDLE_LEN), 3.2f, StrokeCap.Round)
                    }
                    if (state == Machine.Off) drawCircle(Color(0xFFFFD9A8).copy(alpha = (1 - beat) * 0.95f), Cab.PUSK_R * (0.8f + beat * 0.9f), Cab.PUSK, style = Stroke(4f))
                }
                if (lamp > 0.6f) {
                    val a = ((lamp - 0.6f) / 0.4f).coerceIn(0f, 1f)
                    val style = TextStyle(color = Color(0xFFFFD9B0).copy(alpha = a), fontFamily = Fonts.Body, fontSize = 30f.toSp(),
                        shadow = Shadow(Color(0xFFFF6A10).copy(alpha = a), blurRadius = 16f))
                    Cab.NIXIE.forEachIndexed { n, c ->
                        val t = measurer.measure(digits[n].toString(), style)
                        drawText(t, topLeft = c - Offset(t.size.width / 2f, t.size.height / 2f))
                    }
                }
                if (dead) for (i in 0 until 3) {
                    val p = (beat + i / 3f) % 1f
                    val a = (if (p < 0.2f) p / 0.2f else 1f - (p - 0.2f) / 0.8f) * 0.6f
                    val c = Cab.SMOKE + Offset(-40f * p + (i - 1) * 14f, -260f * p); val r = 26f + 60f * p
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFD8D4CC).copy(alpha = a), Color.Transparent), c, r), r, c)
                }
            }
            if (dim > 0f) drawRect(Color(0xFF05070A), alpha = dim)
        }

        fun dp(px: Float) = with(density) { px.toDp() }
        // «ОТКЛ» внутри открытого шкафа
        if (lamp > 0.6f) Box(
            Modifier.offset(dp(ox + (Cab.OFF.x - Cab.OFF_R) * k), dp(oy + (Cab.OFF.y - Cab.OFF_R) * k)).size(dp(Cab.OFF_R * 2 * k))
                .clip(CircleShape).clickable(onClick = onOff),
        )
        // табличка «НЕ РАБОТАЕТ»
        val sign by animateFloatAsState(if (dead) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = 200f), label = "sign")
        if (sign > 0.01f) Box(
            Modifier.offset(dp(ox + Cab.SIGN.x * k) - 52.dp, dp(oy + Cab.SIGN.y * k))
                .graphicsLayer { scaleX = sign; scaleY = sign; rotationZ = 7f; alpha = sign.coerceIn(0f, 1f) }
                .width(104.dp).background(Palette.PaperLight).padding(6.dp),
        ) { Column { Heavy("НЕ РАБОТАЕТ", 11.sp, lines = 1); Plain("пиши @$SUPPORT_TELEGRAM", 9.sp, Palette.Red, bold = true) } }
    }
}

/** Глаза на экране: спит, бегает глазами, крестики (нет связи), погас (доступ закрыт). Светятся — режим сложения. */
private fun DrawScope.eyes(state: Machine, look: Float, beat: Float) {
    if (state == Machine.Closed) return
    val c = Cab.SCREEN; val gap = Cab.SCREEN_SIZE.width * 0.145f; val ew = Cab.SCREEN_SIZE.width * 0.13f
    val shift = if (state == Machine.Wait) look * Cab.SCREEN_SIZE.width * 0.12f else 0f
    for (s in listOf(-1f, 1f)) {
        val e = c + Offset(s * gap + shift, -2f)
        if (state == Machine.Dead) {
            val a = if (beat % 0.5f < 0.25f) 1f else 0.5f; val r = Cab.SCREEN_SIZE.height * 0.17f
            val red = Color(0xFFFF6A5A).copy(alpha = a)
            drawCircle(Brush.radialGradient(listOf(Color(0x66FF3A2A), Color.Transparent), e, r * 2.4f), r * 2.4f, e, blendMode = BlendMode.Plus)
            drawLine(red, e + Offset(-r, -r), e + Offset(r, r), 4.5f, StrokeCap.Round)
            drawLine(red, e + Offset(-r, r), e + Offset(r, -r), 4.5f, StrokeCap.Round)
        } else {
            val h = when (state) { Machine.Wait, Machine.On -> Cab.SCREEN_SIZE.height * 0.38f; else -> Cab.SCREEN_SIZE.height * (0.08f - 0.03f * sin(beat * 2 * PI.toFloat()).coerceAtLeast(0f)) }
            drawCircle(Brush.radialGradient(listOf(Color(0x553DFF7A), Color.Transparent), e, ew * 2.2f), ew * 2.2f, e, blendMode = BlendMode.Plus)
            drawRoundRect(Palette.Crt, e - Offset(ew / 2, h / 2), Size(ew, h), CornerRadius(3f), blendMode = BlendMode.Plus)
        }
    }
}

@Suppress("unused")
private val keepIntSize = IntSize.Zero
