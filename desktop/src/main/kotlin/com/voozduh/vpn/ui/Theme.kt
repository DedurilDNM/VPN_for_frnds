package com.voozduh.vpn.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

/** Шрифты из ресурсов (на Android — свой Theme.kt с теми же именами, шрифты из res/font). */
object Fonts {
    val Display = FontFamily(Font("fonts/montserrat_blackitalic.ttf", FontWeight.Black, FontStyle.Italic))
    val Body = FontFamily(
        Font("fonts/montserrat_medium.ttf", FontWeight.Normal),
        Font("fonts/montserrat_extrabold.ttf", FontWeight.SemiBold),
        Font("fonts/montserrat_extrabold.ttf", FontWeight.Bold),
        Font("fonts/montserrat_extrabold.ttf", FontWeight.ExtraBold),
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
            primary = Palette.Ink, onPrimary = Palette.Paper, secondary = Palette.Red,
            background = Palette.Paper, onBackground = Palette.Ink, surface = Palette.Paper, onSurface = Palette.Ink,
            outline = Palette.Ink, error = Palette.Red,
        ),
        typography = typography,
        content = content,
    )
}
