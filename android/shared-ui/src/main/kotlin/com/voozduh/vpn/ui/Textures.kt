package com.voozduh.vpn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Фактуры материалов (эмаль со сколами, кремовая краска, бетонная стена, бумага плаката).
 * Рисуются один раз в память при первом показе; seed фиксированный — у всех одинаковый «износ».
 */
internal object Tex {
    const val W = 400   // px, рисуется растянутым под размер элемента
    const val H = 660

    fun make(w: Int, h: Int, draw: DrawScope.(Random) -> Unit): ImageBitmap {
        val img = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(img), Size(w.toFloat(), h.toFloat())) {
            draw(Random(7))
        }
        return img
    }

    private fun DrawScope.blots(r: Random, n: Int, colors: List<Color>, minR: Float, maxR: Float) {
        repeat(n) {
            drawCircle(colors[r.nextInt(colors.size)], minR + r.nextFloat() * (maxR - minR),
                Offset(r.nextFloat() * size.width, r.nextFloat() * size.height))
        }
    }

    private fun DrawScope.grain(r: Random, n: Int, alpha: Float) {
        repeat(n) {
            val c = if (r.nextBoolean()) Color.Black else Color.White
            drawRect(c.copy(alpha = r.nextFloat() * alpha), Offset(r.nextFloat() * size.width, r.nextFloat() * size.height), Size(2f, 2f))
        }
    }

    /** Неровный скол: многоугольник вокруг точки. */
    private fun chip(r: Random, cx: Float, cy: Float, s: Float): Path = Path().apply {
        var a = 0f
        var first = true
        while (a < 6.28f) {
            val rr = s * (0.5f + r.nextFloat() * 0.7f)
            val x = cx + cos(a) * rr
            val y = cy + sin(a) * rr * 0.8f
            if (first) moveTo(x, y) else lineTo(x, y)
            first = false
            a += 0.5f
        }
        close()
    }

    /** Красная эмаль: пятна, грязь книзу, сколы до грунта и металла по краям, царапины. */
    val enamel: ImageBitmap by lazy {
        make(W, H) { r ->
            drawRect(Palette.Enamel)
            blots(r, 900, listOf(Color(0x1A780A06), Color(0x12DC4632)), 6f, 28f)
            drawRect(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color(0x73281408)))
            repeat(90) {
                val edge = r.nextFloat() < 0.6f
                val cx = if (edge) (if (r.nextBoolean()) r.nextFloat() * 28f else size.width - r.nextFloat() * 28f) else r.nextFloat() * size.width
                val cy = r.nextFloat() * size.height
                val s = if (edge) 4f + r.nextFloat() * 12f else 2f + r.nextFloat() * 7f
                drawPath(chip(r, cx, cy, s * 1.3f), Color(0xFF3B2B22))
                drawPath(chip(r, cx, cy, s * 0.8f), Color(0xFF9EA2A6))
            }
            repeat(140) {
                val x = r.nextFloat() * size.width
                val y = r.nextFloat() * size.height
                drawLine(Color.White.copy(alpha = 0.08f + r.nextFloat() * 0.15f), Offset(x, y),
                    Offset(x + (r.nextFloat() - 0.5f) * 60f, y + (r.nextFloat() - 0.5f) * 32f), strokeWidth = 0.8f + r.nextFloat())
            }
            grain(r, 9000, 0.10f)
        }
    }

    /** Кремовая краска внутри шкафа. */
    val cream: ImageBitmap by lazy {
        make(W, H) { r ->
            drawRect(Palette.Cream)
            blots(r, 600, listOf(Color(0x0F5A4628), Color(0x08000000)), 4f, 24f)
            repeat(50) { drawPath(chip(r, r.nextFloat() * size.width, r.nextFloat() * size.height, 2f + r.nextFloat() * 4f), Color(0x40A8231B)) }
            grain(r, 7000, 0.08f)
        }
    }

    /** Стена комнаты: бетон с пятнами и трещинками. */
    val wall: ImageBitmap by lazy {
        make(W, H) { r ->
            drawRect(Color(0xFF6D655B))
            blots(r, 1600, listOf(Color(0x14000000), Color(0x0FFFF0DC)), 2f, 20f)
            repeat(26) {
                var x = r.nextFloat() * size.width
                var y = r.nextFloat() * size.height
                val p = Path().apply { moveTo(x, y) }
                repeat(5) { x += (r.nextFloat() - 0.5f) * 40f; y += r.nextFloat() * 32f; p.lineTo(x, y) }
                drawPath(p, Color(0x2E1E1914), style = Stroke(1.2f))
            }
            grain(r, 9000, 0.12f)
        }
    }

    /** Бумага плаката: пятна, сгибы. */
    val paper: ImageBitmap by lazy {
        make(W, H) { r ->
            drawRect(Palette.PaperLight)
            blots(r, 500, listOf(Color(0x0F785A32)), 4f, 30f)
            drawLine(Color(0x2E503C28), Offset(size.width / 2, 0f), Offset(size.width / 2 + 5f, size.height), 2f)
            drawLine(Color(0x2E503C28), Offset(0f, size.height / 2), Offset(size.width, size.height / 2 - 6f), 2f)
            grain(r, 9000, 0.12f)
        }
    }
}

/** Фактура, растянутая на всю область (с фактурой рисуют фон шкафа, стены, бумаги). */
internal fun DrawScope.texture(img: ImageBitmap, alpha: Float = 1f) =
    drawImage(img, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)), alpha = alpha)

@Composable
internal fun rememberTextures() = remember { listOf(Tex.enamel, Tex.cream, Tex.wall, Tex.paper) }
