package com.voozduh.vpn.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.voozduh.vpn.R

/** Шрифты из res/font (на Windows — свой Theme.kt с теми же именами): плакатный Montserrat. */
object Fonts {
    /** Заголовки, кнопки, таблички: Black Italic. */
    val Display = FontFamily(Font(R.font.montserrat_blackitalic, FontWeight.Black, FontStyle.Italic))
    /** Текст. */
    val Body = FontFamily(
        Font(R.font.montserrat_medium, FontWeight.Normal),
        Font(R.font.montserrat_extrabold, FontWeight.SemiBold),
        Font(R.font.montserrat_extrabold, FontWeight.Bold),
        Font(R.font.montserrat_extrabold, FontWeight.ExtraBold),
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
