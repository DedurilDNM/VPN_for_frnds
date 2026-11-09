package com.voozduh.vpn.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Что показывает шкаф. */
enum class Machine { Off, Wait, On, Stopping, Dead, Closed }

// Размеры шкафа в dp (как в макете): корпус 200×330, вокруг место под ручку сбоку и цоколь.
private const val BW = 200f
private const val BH = 330f
internal const val CAB_W = 224f
internal const val CAB_H = 348f
private const val BX = 12f   // корпус внутри рамки шкафа

/** Силуэт корпуса: прямые стенки, верх — пол-эллипса (обтекаемый «холодильник»). */
private fun archPath(w: Float, h: Float, ry: Float, part: Int): Path = Path().apply {
    // part: 0 — весь, -1 — левая половина, 1 — правая
    when (part) {
        0 -> { moveTo(0f, h); lineTo(0f, ry); arcTo(Rect(0f, 0f, w, ry * 2), 180f, 180f, false); lineTo(w, h); close() }
        -1 -> { moveTo(0f, h); lineTo(0f, ry); arcTo(Rect(0f, 0f, w * 2, ry * 2), 180f, 90f, false); lineTo(w, h); close() }
        else -> { moveTo(0f, h); lineTo(0f, 0f); arcTo(Rect(-w, 0f, w, ry * 2), 270f, 90f, false); lineTo(w, h); close() }
    }
}

private val BodyShape = GenericShape { s, _ -> addPath(archPath(s.width, s.height, s.height * 0.23f, 0)) }
private val LeftDoor = GenericShape { s, _ -> addPath(archPath(s.width, s.height, s.height * 0.23f, -1)) }
private val RightDoor = GenericShape { s, _ -> addPath(archPath(s.width, s.height, s.height * 0.23f, 1)) }

/**
 * Красный эмалевый шкаф — главный «прибор» приложения.
 * Выключен: лицо на экране спит, на дверце мигает «ПУСК». Подключение: глаза бегают, шкаф трясётся.
 * Подключено: дверцы распахиваются, внутри крутятся шестерни, горит лампа, на газоразрядных цифрах — минуты в сети;
 * красная «ОТКЛ» внутри — отключиться. Нет связи: глаза-крестики, дверца висит и скрипит, дым и искры.
 */
@Composable
internal fun Cabinet(state: Machine, tilt: Offset, minutes: Int, onTap: () -> Unit, onOff: () -> Unit, modifier: Modifier = Modifier) {
    val on = state == Machine.On
    val dead = state == Machine.Dead
    val loop = rememberInfiniteTransition(label = "cab")
    val shake by loop.animateFloat(-1.5f, 1.5f, infiniteRepeatable(tween(70, easing = LinearEasing), RepeatMode.Reverse), label = "shake")
    val creak by loop.animateFloat(-14f, -24f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "creak")
    val spin by loop.animateFloat(0f, 360f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "spin")
    val beat by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "beat")
    val open by animateFloatAsState(if (on) 112f else 0f, spring(dampingRatio = 0.45f, stiffness = 45f), label = "open")
    val slump by animateFloatAsState(if (dead) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = 120f), label = "slump")
    val leftAngle = if (dead) creak * slump else -open
    val rightAngle = open

    val tapEnabled = state == Machine.Off || state == Machine.Dead
    Box(
        modifier.requiredSize(CAB_W.dp, CAB_H.dp).graphicsLayer {
            rotationY = if (on || state == Machine.Closed) 0f else tilt.x * 8f
            rotationX = if (on) 0f else -tilt.y * 3f
            rotationZ = -2.2f * slump
            translationY = 4.dp.toPx() * slump
            translationX = if (state == Machine.Wait) shake.dp.toPx() else 0f
            cameraDistance = 14f * density
        }.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = tapEnabled, onClick = onTap),
    ) {
        // цоколь и ручка сбоку
        Box(Modifier.offset((BX - 6).dp, (BH - 4).dp).size((BW + 12).dp, 18.dp).clip(RoundedCornerShape(3.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFCFD3D8), Color(0xFF6B7178), Color(0xFF2E3236)))))
        // корпус: внутренности + толщина стенок
        Box(Modifier.offset(BX.dp, 0.dp).size(BW.dp, BH.dp)) {
            Interior(on, spin, minutes, onOff)
            Canvas(Modifier.fillMaxSize()) {
                drawPath(archPath(size.width, size.height, size.height * 0.23f, 0), Palette.EnamelDark, style = Stroke(9.dp.toPx()))
            }
            Door(left = true, angle = leftAngle, front = { LeftFront(state) }, back = { LeftBack() })
            Door(left = false, angle = rightAngle, front = { RightFront(state, beat) }, back = { RightBack() })
            if (dead || slump > 0.01f) DeadFx(slump, beat)
        }
        Box(Modifier.offset((BX + BW - 8).dp, 82.dp).size(20.dp).clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color.White, Color(0xFFAAB0B8), Color(0xFF3E434A)), center = Offset(14f, 12f))))
    }
}

@Composable
private fun BoxScope.Door(left: Boolean, angle: Float, front: @Composable BoxScope.() -> Unit, back: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.align(if (left) Alignment.TopStart else Alignment.TopEnd).size((BW / 2).dp, BH.dp)
            .graphicsLayer {
                rotationY = angle
                transformOrigin = TransformOrigin(if (left) 0f else 1f, 0.5f)
                cameraDistance = 10f * density
            }
            .clip(if (left) LeftDoor else RightDoor),
    ) {
        if (abs(angle) <= 90f) front()
        else Box(Modifier.fillMaxSize().graphicsLayer { scaleX = -1f }, content = back)
    }
}

/** Эмаль двери: половина общей фактуры + объём (свет слева сверху). */
private fun DrawScope.doorEnamel(left: Boolean) {
    val img = Tex.enamel
    drawImage(img, srcOffset = IntOffset(if (left) 0 else img.width / 2, 0), srcSize = IntSize(img.width / 2, img.height),
        dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    if (left) drawRect(Brush.horizontalGradient(0f to Color(0x38FFFFFF), 0.25f to Color(0x10FFFFFF), 0.45f to Color.Transparent))
    else drawRect(Brush.horizontalGradient(0.4f to Color.Transparent, 1f to Color(0x66000000)))
    drawRect(Brush.verticalGradient(0.75f to Color.Transparent, 1f to Color(0x66000000)))
    // щель между дверцами
    val x = if (left) size.width - 1.dp.toPx() else 0f
    drawLine(if (left) Color(0x99000000) else Color(0x33FFFFFF), Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
}

private val ChromeRing = Brush.verticalGradient(listOf(Color(0xFFF4F6F8), Color(0xFF8B939E), Color(0xFFE3E7EC)))

@Composable
private fun BoxScope.Trim(left: Boolean) =
    Box(Modifier.offset(if (left) 6.dp else 0.dp, 128.dp).size((BW / 2 - 6).dp, 7.dp)
        .clip(if (left) RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp) else RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
        .background(ChromeRing))

/** Половина арки (окно выдачи) — тёмная ниша в хромовом ободе. */
@Composable
private fun BoxScope.ArchHalf(left: Boolean) {
    val shape = if (left) RoundedCornerShape(topStart = 54.dp) else RoundedCornerShape(topEnd = 54.dp)
    Box(Modifier.offset(if (left) 46.dp else 0.dp, 150.dp).size(54.dp, 58.dp).border(4.dp, Palette.Chrome, shape).padding(4.dp).clip(shape)
        .background(Brush.verticalGradient(listOf(Color(0xFF3A312A), Color(0xFF1A1512))))
        .drawBehind { drawRect(Brush.linearGradient(0f to Color(0x40FFFFFF), 0.25f to Color(0x40FFFFFF), 0.26f to Color.Transparent)) })
}

@Composable
private fun BoxScope.LeftFront(state: Machine) {
    Canvas(Modifier.fillMaxSize()) { doorEnamel(true) }
    Face(state, Modifier.offset(20.dp, 60.dp))
    Trim(true)
    ArchHalf(true)
    Column(Modifier.offset(18.dp, 248.dp).rotate(-7f)) {
        Heavy("СВОИ", 10.sp, Color(0x8CF5EBDC)); Heavy("НЕ СДАЮТСЯ", 10.sp, Color(0x8CF5EBDC))
    }
    Heavy("ВЗ-01", 9.sp, Color(0xAAFFD9D0), Modifier.offset(14.dp, 296.dp))
}

@Composable
private fun BoxScope.RightFront(state: Machine, beat: Float) {
    Canvas(Modifier.fillMaxSize()) { doorEnamel(false) }
    Gauge(state, Modifier.offset(14.dp, 60.dp))
    Trim(false)
    ArchHalf(false)
    // «ПУСК»: красная кнопка, вокруг пульсирует кольцо — понятно, куда жать
    Box(Modifier.offset(12.dp, 214.dp).size(50.dp), contentAlignment = Alignment.Center) {
        if (state == Machine.Off) Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color(0xFFFFD2A0).copy(alpha = (1 - beat) * 0.9f), size.minDimension / 2 * (0.7f + beat * 0.6f), style = Stroke(3.dp.toPx()))
        }
        Box(Modifier.size(34.dp).border(4.dp, Palette.Chrome, CircleShape).padding(4.dp).clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color(0xFFFF9A8A), Color(0xFFD32A1E), Color(0xFF6E0A05)), center = Offset(30f, 26f))))
    }
    Heavy("ПУСК", 9.sp, Palette.Sun, Modifier.offset(25.dp, 262.dp))
}

@Composable
private fun BoxScope.LeftBack() {
    Canvas(Modifier.fillMaxSize()) { texture(Tex.cream); drawRect(Palette.Enamel, style = Stroke(8.dp.toPx())) }
    Box(Modifier.offset(8.dp, 120.dp).rotate(-5f).width(86.dp).background(Color(0xFFF2E7A6)).padding(5.dp)) {
        Column { Heavy("СЛОМАЛОСЬ?", 9.sp, lines = 1); Heavy("@$SUPPORT_TELEGRAM", 10.sp, Palette.Red, lines = 1) }
    }
}

@Composable
private fun BoxScope.RightBack() {
    Canvas(Modifier.fillMaxSize()) { texture(Tex.cream); drawRect(Palette.Enamel, style = Stroke(8.dp.toPx())) }
    Box(Modifier.offset(14.dp, 96.dp).rotate(3f).background(Palette.Dark).padding(horizontal = 7.dp, vertical = 5.dp)) {
        Column { Heavy("ДВЕРЬ", 10.sp, Palette.PaperLight); Heavy("ЗАКРЫВАЙ!", 10.sp, Palette.PaperLight) }
    }
}

/** Экран-«лицо»: спит, бегает глазами, крестики (нет связи), гаснет (доступ закрыт). */
@Composable
private fun Face(state: Machine, modifier: Modifier) {
    val loop = rememberInfiniteTransition(label = "face")
    val look by loop.animateFloat(-8f, 8f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "look")
    val flick by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "flick")
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.size(62.dp, 46.dp).border(4.dp, Palette.Chrome, shape).padding(4.dp).clip(shape)
        .background(Brush.radialGradient(listOf(Color(0xFF123425), Color(0xFF050D09))))) {
        Canvas(Modifier.fillMaxSize()) {
            val bright = when {
                state == Machine.Closed -> 0.25f
                state == Machine.Dead -> if (flick in 0.6f..0.66f || flick < 0.08f) 1.4f else if (flick > 0.66f) 0.35f else 1f
                else -> 1f
            }
            val cy = size.height * 0.42f
            val gap = 11.dp.toPx()
            val eye = Palette.Crt.copy(alpha = (bright).coerceAtMost(1f))
            when (state) {
                Machine.Dead -> listOf(-gap, gap).forEach { dx ->
                    val c = Offset(size.width / 2 + dx, cy); val r = 5.dp.toPx()
                    val red = Color(0xFFFF6A5A).copy(alpha = bright.coerceAtMost(1f))
                    drawLine(red, c + Offset(-r, -r), c + Offset(r, r), 3.dp.toPx(), StrokeCap.Round)
                    drawLine(red, c + Offset(-r, r), c + Offset(r, -r), 3.dp.toPx(), StrokeCap.Round)
                }
                Machine.Closed -> Unit
                Machine.Wait, Machine.On -> listOf(-gap, gap).forEach { dx ->
                    val w = 10.dp.toPx(); val h = 12.dp.toPx()
                    drawRoundRect(eye, Offset(size.width / 2 + dx - w / 2 + (if (state == Machine.Wait) look.dp.toPx() else 0f), cy - h / 2),
                        Size(w, h), CornerRadius(5.dp.toPx()))
                }
                else -> listOf(-gap, gap).forEach { dx ->
                    val w = 10.dp.toPx(); val h = 3.dp.toPx()
                    drawRoundRect(eye, Offset(size.width / 2 + dx - w / 2, cy - h / 2), Size(w, h), CornerRadius(2.dp.toPx()))
                }
            }
            var y = 0f
            while (y < size.height) { drawRect(Color(0x55000000), Offset(0f, y + 2.dp.toPx()), Size(size.width, 1.dp.toPx())); y += 3.dp.toPx() }
            drawCircle(Brush.radialGradient(listOf(Color(0x50FFFFFF), Color.Transparent), Offset(size.width * .3f, size.height * .25f), size.width * .35f))
        }
    }
}

/** Стрелочный прибор на правой дверце. */
@Composable
private fun Gauge(state: Machine, modifier: Modifier) {
    val target = when (state) { Machine.Wait -> -10f; Machine.On -> 48f; Machine.Off, Machine.Stopping -> -70f; else -> -82f }
    val a by animateFloatAsState(target, spring(dampingRatio = 0.4f, stiffness = 60f), label = "needle")
    val loop = rememberInfiniteTransition(label = "gauge")
    val tw by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(2000, easing = LinearEasing)), label = "tw")
    val twitch = if (state == Machine.Dead && tw in 0.8f..0.86f) 22f else 0f
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.size(60.dp, 46.dp).border(4.dp, Palette.Chrome, shape).padding(4.dp).clip(shape)
        .background(Brush.verticalGradient(listOf(Color(0xFFD8CDB0), Color(0xFFF3EAD2))))) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height - 6.dp.toPx())
            val r1 = 17.dp.toPx(); val r2 = 21.dp.toPx()
            var deg = -90f
            while (deg <= 90f) {
                val rad = (deg - 90f) * PI.toFloat() / 180f
                drawLine(Color(0xFF3A3A3A), c + Offset(cos(rad) * r1, sin(rad) * r1), c + Offset(cos(rad) * r2, sin(rad) * r2), 1.5.dp.toPx())
                deg += 15f
            }
            rotate(a + twitch, c) { drawLine(Palette.Red, c, c - Offset(0f, 22.dp.toPx()), 2.dp.toPx(), StrokeCap.Round) }
            drawCircle(Color(0xFF3A3A3A), 2.5.dp.toPx(), c)
            val glare = Path().apply { moveTo(0f, 0f); lineTo(size.width * .55f, 0f); lineTo(0f, size.height * .45f); close() }
            drawPath(glare, Color(0x55FFFFFF))
        }
    }
}

/** Внутренности: задняя стенка, боковины, шестерни, лампа, цифры, провода, кнопка «ОТКЛ». */
@Composable
private fun BoxScope.Interior(on: Boolean, spin: Float, minutes: Int, onOff: () -> Unit) {
    val glow by animateColorAsState(if (on) Color(0xFFFFC070) else Color(0xFF4A2A14), tween(800), label = "glow")
    Canvas(Modifier.fillMaxSize()) {
        val path = archPath(size.width, size.height, size.height * 0.23f, 0)
        clipPath(path) {
            texture(Tex.cream)
            drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0xAA000000)), Offset(size.width / 2, size.height * .3f), size.height * .7f))
            // боковины и пол — глубина шкафа
            drawRect(Brush.horizontalGradient(listOf(Color(0x99000000), Color.Transparent), 0f, 30.dp.toPx()))
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color(0x99000000)), size.width - 30.dp.toPx(), size.width))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x88000000)), size.height - 40.dp.toPx(), size.height))
            val d = density
            gear(Offset(62 * d, 100 * d), 40 * d, 14, spin)
            gear(Offset(117 * d, 129 * d), 25 * d, 10, -spin * 1.55f)
            gear(Offset(147 * d, 71 * d), 19 * d, 8, spin * 2.1f)
            // лампа
            val tube = Rect(Offset(156 * d, 96 * d), Size(18 * d, 46 * d))
            if (on) drawCircle(Brush.radialGradient(listOf(Color(0x88FF8A2A), Color.Transparent), tube.center, 34 * d), 34 * d, tube.center)
            drawRoundRect(Color(0xFF2A1E16), tube.topLeft, tube.size, CornerRadius(9 * d))
            drawRoundRect(glow, Offset(tube.left + 7 * d, tube.top + 14 * d), Size(4 * d, 22 * d), CornerRadius(2 * d))
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0x15FFFFFF), Color(0x70FFFFFF), Color(0x15FFFFFF), Color(0x35FFFFFF)), tube.left, tube.right),
                tube.topLeft, tube.size, CornerRadius(9 * d))
            // провода
            val cables = listOf(Palette.Red, Color(0xFF2F5BA8), Palette.Ochre, Color(0xFF3A3A3A))
            cables.forEachIndexed { i, col ->
                val y0 = (240 + i * 16) * d
                val p = Path().apply {
                    moveTo(9 * d, y0)
                    cubicTo(50 * d, y0 - 30 * d, 70 * d, y0 + 48 * d, 110 * d, y0 + 10 * d)
                    cubicTo(140 * d, y0 - 20 * d, 170 * d, y0 + 20 * d, 191 * d, y0 - 10 * d)
                }
                drawPath(p, col, style = Stroke((6 + if (i == 3) 1 else 0) * d))
            }
        }
    }
    Heavy("2.0", 15.sp, Palette.Red, Modifier.offset(84.dp, 30.dp))
    // газоразрядные цифры: минуты в сети
    Row(Modifier.offset(14.dp, 166.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF141010))
        .border(2.dp, Color(0xFF8A826E), RoundedCornerShape(5.dp)).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom) {
        "%02d".format(minutes.coerceIn(0, 99)).forEach { ch ->
            Box(Modifier.size(26.dp, 38.dp).clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF3A2A20), Color(0xFF120C0A)))), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Text(ch.toString(), color = if (on) Color(0xFFFFD2A0) else Color(0xFF5A2C18), fontSize = 26.sp,
                    fontFamily = Fonts.Body, style = androidx.compose.ui.text.TextStyle(shadow = if (on)
                        androidx.compose.ui.graphics.Shadow(Palette.Nixie, blurRadius = 14f) else null))
            }
        }
        Plain("МИН", 9.sp, Color(0xFF8A826E), bold = true)
    }
    // «ОТКЛ» — отключиться, когда дверцы открыты
    Column(Modifier.offset(126.dp, 160.dp).width(64.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = on, onClick = onOff), contentAlignment = Alignment.Center) {
            Box(Modifier.size(38.dp).border(5.dp, Color(0xFF2E3236), CircleShape).padding(5.dp).clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xFFFF9A8A), Color(0xFFD32A1E), Color(0xFF6E0A05)), center = Offset(26f, 22f))))
        }
        Label("ОТКЛ", Palette.Dark, Palette.PaperLight, 10.sp)
    }
}

private fun DrawScope.gear(c: Offset, r: Float, teeth: Int, angle: Float) {
    drawCircle(Color(0x55000000), r, c + Offset(0f, r * 0.08f))
    rotate(angle, c) {
        val tw = (2 * PI * r / teeth / 2).toFloat()
        for (i in 0 until teeth) rotate(i * 360f / teeth, c) {
            drawRect(Color(0xFF9A927D), Offset(c.x - tw / 2, c.y - r), Size(tw, r * 0.26f))
        }
        drawCircle(Color(0xFFB9B19C), r * 0.82f, c)
        drawCircle(Color(0xFF8A826E), r * 0.56f, c)
        drawCircle(Color(0xFFCFC7B0), r * 0.50f, c)
        drawRect(Color(0xFF6A6352), Offset(c.x - r * 0.08f, c.y - r * 0.62f), Size(r * 0.16f, r * 1.24f))
        drawRect(Color(0xFF6A6352), Offset(c.x - r * 0.62f, c.y - r * 0.08f), Size(r * 1.24f, r * 0.16f))
        drawCircle(Color(0xFF4F4A40), r * 0.16f, c)
    }
}

/** Нет связи: дым из щели, искры из-под «ПУСКа», табличка «НЕ РАБОТАЕТ». */
@Composable
private fun BoxScope.DeadFx(slump: Float, beat: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val d = density
        for (i in 0 until 3) {
            val p = (beat + i / 3f) % 1f
            val a = (if (p < 0.2f) p / 0.2f else 1f - (p - 0.2f) / 0.8f) * 0.7f * slump
            val c = Offset((100 - 8 + i * 8) * d - 30 * d * p, 120 * d - 150 * d * p)
            val rad = (11 + 22 * p) * d
            drawCircle(Brush.radialGradient(listOf(Color(0xFFD8D4CC).copy(alpha = a), Color.Transparent), c, rad), rad, c)
        }
        if (beat < 0.18f) {
            val s = beat / 0.18f
            listOf(Offset(14f, -10f), Offset(-10f, -16f), Offset(22f, 6f)).forEach { o ->
                drawCircle(Color(0xFFFFF3A0), 1.8f * d, Offset((137 + o.x * s) * d, (238 + o.y * s) * d))
            }
        }
    }
    Box(Modifier.offset(92.dp, 232.dp).graphicsLayer { scaleX = slump; scaleY = slump; rotationZ = 8f; alpha = slump }
        .width(104.dp).background(Palette.PaperLight).padding(6.dp)) {
        Column { Heavy("НЕ РАБОТАЕТ", 11.sp, lines = 1); Plain("пиши @$SUPPORT_TELEGRAM", 9.sp, Palette.Red, bold = true) }
    }
}
