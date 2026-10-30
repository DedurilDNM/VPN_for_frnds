package com.voozduh.vpn.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val BgTop = Color(0xFF070B1F)
    val BgBottom = Color(0xFF142057)
    val Sky = Color(0xFF5EE7FF)
    val Mint = Color(0xFF6BFFC8)
    val Periwinkle = Color(0xFF7C9CFF)
    val Text = Color(0xFFF2F5FF)
    val Muted = Color(0xFF9AA7D9)
    val Glass = Color(0x14FFFFFF)
    val GlassBorder = Color(0x26FFFFFF)
    val Error = Color(0xFFFF7A8A)
}

@Composable
fun VoozduhTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Sky,
            onPrimary = Palette.BgTop,
            secondary = Palette.Periwinkle,
            background = Palette.BgTop,
            surface = Palette.BgTop,
            onSurface = Palette.Text,
            onBackground = Palette.Text,
            error = Palette.Error,
        ),
        content = content,
    )
}
