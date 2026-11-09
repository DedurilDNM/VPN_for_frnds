package com.voozduh.vpn.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// ---------- шрифт плаката ----------

/** Плакатный жирный курсив (Montserrat Black Italic) — заголовки, кнопки, таблички. */
@Composable
internal fun Heavy(text: String, size: TextUnit, color: Color = Palette.Dark, modifier: Modifier = Modifier,
                   align: TextAlign? = null, lines: Int = Int.MAX_VALUE) =
    Text(text, modifier, color = color, fontFamily = Fonts.Display, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic,
        fontSize = size, lineHeight = size * 1.05f, textAlign = align, maxLines = lines)

/** Обычный текст плаката. */
@Composable
internal fun Plain(text: String, size: TextUnit = 13.sp, color: Color = Palette.Dark, modifier: Modifier = Modifier,
                   bold: Boolean = false, align: TextAlign? = null) =
    Text(text, modifier, color = color, fontFamily = Fonts.Body, fontWeight = if (bold) FontWeight.ExtraBold else FontWeight.Normal,
        fontSize = size, lineHeight = size * 1.4f, textAlign = align)

/** Плашка: цветной прямоугольник с белым курсивом (как заголовки в артбуке). */
@Composable
internal fun Label(text: String, bg: Color = Palette.Red, fg: Color = Color.White, size: TextUnit = 12.sp, modifier: Modifier = Modifier) =
    Box(modifier.background(bg).padding(horizontal = 9.dp, vertical = 6.dp)) { Heavy(text, size, fg, lines = 1) }

/** Кнопка-плашка с жёсткой тенью; при нажатии «вдавливается». [fill] — во всю ширину. */
@Composable
internal fun BlockButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    bg: Color = Palette.Red, fg: Color = Color.White, shadow: Color = Color.Black,
    size: TextUnit = 15.sp, height: Dp = 48.dp, enabled: Boolean = true, fill: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val push = if (pressed && enabled) 3.dp else 0.dp
    Box(modifier.height(height + 4.dp)) {
        Box(Modifier.matchParentSize().padding(start = 4.dp, top = 4.dp).background(shadow))
        Box(
            Modifier.padding(end = 4.dp, bottom = 4.dp).height(height).let { if (fill) it.fillMaxWidth() else it }
                .offset(push, push).background(if (enabled) bg else Palette.Faded)
                .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) { Heavy(text, size, fg, lines = 1, align = TextAlign.Center) }
    }
}

/** Ссылка на поддержку в Telegram. */
@Composable
internal fun SupportLine(prefix: String = "Пиши ", color: Color = Palette.Dark) {
    val uri = LocalUriHandler.current
    Text(
        buildSupport(prefix), color = color, fontFamily = Fonts.Body, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp,
        modifier = Modifier.clickable { runCatching { uri.openUri("https://t.me/$SUPPORT_TELEGRAM") } }.padding(vertical = 4.dp),
    )
}

private fun buildSupport(prefix: String) = androidx.compose.ui.text.buildAnnotatedString {
    append(prefix)
    pushStyle(androidx.compose.ui.text.SpanStyle(color = Palette.Red))
    append("@$SUPPORT_TELEGRAM")
    pop()
}

// ---------- бумага: лист, скотч, рваный край ----------

/** Рваный край листа: зубцы по периметру (как у сорванного плаката). */
internal val TornShape = GenericShape { s, _ ->
    val w = s.width; val h = s.height
    val top = listOf(0f to .01f, .06f to 0f, .14f to .012f, .24f to .003f, .38f to .01f, .52f to 0f, .66f to .011f, .80f to .002f, .92f to .01f, 1f to 0f)
    moveTo(0f, h * .01f)
    top.forEach { (x, y) -> lineTo(w * x, h * y) }
    listOf(.14f to .994f, .30f to 1f, .48f to .992f, .66f to 1f, .84f to .993f, 1f to 1f).forEach { (y, x) -> lineTo(w * x, h * y) }
    listOf(.86f to .992f, .70f to 1f, .52f to .99f, .34f to 1f, .18f to .991f, 0f to 1f).forEach { (x, y) -> lineTo(w * x, h * y) }
    listOf(.82f to .007f, .64f to 0f, .46f to .008f, .28f to 0f, .12f to .006f).forEach { (y, x) -> lineTo(w * x, h * y) }
    close()
}

/** Лист бумаги с фактурой и жёсткой тенью. */
@Composable
internal fun PaperSheet(modifier: Modifier = Modifier, shadowColor: Color = Color.Black, tilt: Float = 0f,
                        content: @Composable BoxScope.() -> Unit) {
    Box(modifier.rotate(tilt)) {
        Box(Modifier.matchParentSize().offset(5.dp, 5.dp).background(shadowColor))
        Box(Modifier.drawBehind { drawRect(Palette.PaperLight); texture(Tex.paper) }.padding(16.dp), content = content)
    }
}

/** Полоска скотча. */
@Composable
internal fun Tape(modifier: Modifier = Modifier, angle: Float) =
    Box(modifier.size(70.dp, 22.dp).rotate(angle).background(Color(0xB0F2ECD0)))

/** Штамп: двойная рамка, курсив. */
@Composable
internal fun Stamp(text: String, color: Color = Palette.Red, textSize: TextUnit = 22.sp, modifier: Modifier = Modifier) =
    Box(modifier.drawBehind {
        val s = 3.dp.toPx()
        drawRect(color, style = androidx.compose.ui.graphics.drawscope.Stroke(s))
        drawRect(color, topLeft = Offset(s * 2, s * 2), size = androidx.compose.ui.geometry.Size(size.width - s * 4, size.height - s * 4),
            style = androidx.compose.ui.graphics.drawscope.Stroke(s / 2))
    }.padding(horizontal = 12.dp, vertical = 8.dp)) { Heavy(text, textSize, color, lines = 1) }

/** Окно-табличка поверх экрана: затемнение + лист падает сверху с пружиной. */
@Composable
internal fun DropPlate(visible: Boolean, onDismiss: (() -> Unit)?, content: @Composable () -> Unit) {
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color(0xB0000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss?.invoke() })
    }
    AnimatedVisibility(
        visible,
        enter = slideInVertically(spring(dampingRatio = 0.55f, stiffness = 260f)) { -it * 2 },
        exit = slideOutVertically(tween(260)) { -it * 2 },
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = 380.dp).fillMaxWidth()) { content() }
        }
    }
}

// ---------- наклон (полу-3D) ----------

/** Наклон −1..1 по осям: от пальца/мыши, а без касаний — медленное покачивание. */
@Stable
internal class Tilt {
    var pointer by mutableStateOf<Offset?>(null)
    var at by mutableLongStateOf(0L)
}

internal fun Modifier.tiltInput(t: Tilt) = pointerInput(t) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull() ?: continue
            if (e.type == PointerEventType.Exit) { t.pointer = null; continue }
            val w = size.width.coerceAtLeast(1); val h = size.height.coerceAtLeast(1)
            t.pointer = Offset((c.position.x / w * 2 - 1).coerceIn(-1f, 1f), (c.position.y / h * 2 - 1).coerceIn(-1f, 1f))
            t.at = System.currentTimeMillis()
        }
    }
}

@Composable
internal fun rememberTiltValue(t: Tilt, active: Boolean = true): Offset {
    if (!active) return Offset.Zero
    val sway = rememberInfiniteTransition(label = "sway")
    val sx by sway.animateFloat(-0.5f, 0.5f, infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sx")
    val sy by sway.animateFloat(-0.25f, 0.25f, infiniteRepeatable(tween(3400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sy")
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val p = t.pointer
    val target = if (p != null && now - t.at < 3000) p else Offset(sx, sy)
    val v by animateOffsetAsState(target, spring(stiffness = 120f), label = "tilt")
    return v
}

// ---------- переход вход ↔ приложение ----------

/** Вход → приложение: плакат падает вниз; выход → плакат опускается сверху. */
@Composable
fun AppScreens(loggedIn: Boolean, login: @Composable () -> Unit, home: @Composable () -> Unit) {
    AnimatedContent(
        loggedIn,
        transitionSpec = {
            if (targetState) fadeIn(tween(400, 250)) togetherWith slideOutVertically(tween(700)) { it + it / 5 }
            else slideInVertically(spring(dampingRatio = 0.6f, stiffness = 180f)) { -it } togetherWith fadeOut(tween(500))
        },
        label = "screens",
    ) { inApp -> if (inApp) home() else login() }
}

