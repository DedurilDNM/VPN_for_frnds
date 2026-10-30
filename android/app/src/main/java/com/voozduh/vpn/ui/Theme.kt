package com.voozduh.vpn.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.voozduh.vpn.R

/** Агитплакат: бумага, чёрная краска, один красный. */
object Palette {
    val Paper = Color(0xFFECE2CB)
    val Ink = Color(0xFF111111)
    val Red = Color(0xFFC1272D)
    val Muted = Color(0xFF5C5346)
    val Faded = Color(0xFFBDB29A)   // неактивное
    val Error = Red
}

object Fonts {
    /** Заголовки: узкий плакатный гротеск. */
    val Display = FontFamily(Font(R.font.sofia_extra_condensed_black, FontWeight.Black))
    /** Текст. */
    val Body = FontFamily(
        Font(R.font.golos_regular, FontWeight.Normal),
        Font(R.font.golos_semibold, FontWeight.SemiBold),
    )
}

private fun TextStyle.body() = copy(fontFamily = Fonts.Body)

private val typography = Typography().run {
    Typography(
        displayLarge = displayLarge.body(), displayMedium = displayMedium.body(), displaySmall = displaySmall.body(),
        headlineLarge = headlineLarge.body(), headlineMedium = headlineMedium.body(), headlineSmall = headlineSmall.body(),
        titleLarge = titleLarge.body(), titleMedium = titleMedium.body(), titleSmall = titleSmall.body(),
        bodyLarge = bodyLarge.body(), bodyMedium = bodyMedium.body(), bodySmall = bodySmall.body(),
        labelLarge = labelLarge.body(), labelMedium = labelMedium.body(), labelSmall = labelSmall.body(),
    )
}

@Composable
fun VoozduhTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Palette.Ink,
            onPrimary = Palette.Paper,
            secondary = Palette.Red,
            background = Palette.Paper,
            onBackground = Palette.Ink,
            surface = Palette.Paper,
            onSurface = Palette.Ink,
            outline = Palette.Ink,
            error = Palette.Red,
        ),
        typography = typography,
        content = content,
    )
}
