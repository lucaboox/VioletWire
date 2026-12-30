package com.violetwire.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object VwColors {
    val Background = Color(0xFF09090B)
    val OledBlack = Color(0xFF000000)
    val Surface = Color(0xFF111114)
    val SurfaceElevated = Color(0xFF18181B)
    val Border = Color(0xFF242429)
    val Text = Color(0xFFF4F4F5)
    val TextSecondary = Color(0xFFD4D4D8)
    val TextDim = Color(0xFF8F8F99)
    val Violet = Color(0xFF8B5CF6)
    val VioletHover = Color(0xFFA78BFA)
    val Primary = Color(0xFF7C3AED)
    val Danger = Color(0xFFF87171)
    val LiveRed = Color(0xFFEB0400)
    val TwitchPurple = Color(0xFFA970FF)
    val KickGreen = Color(0xFF53FC18)
}

@Composable
fun VioletWireTheme(
    oledMode: Boolean,
    content: @Composable () -> Unit,
) {
    val bg = if (oledMode) VwColors.OledBlack else VwColors.Background
    val surface = if (oledMode) VwColors.OledBlack else VwColors.Surface
    val scheme = darkColorScheme(
        primary = VwColors.Violet,
        onPrimary = Color.White,
        primaryContainer = VwColors.Primary,
        onPrimaryContainer = Color.White,
        secondary = VwColors.VioletHover,
        background = bg,
        onBackground = VwColors.Text,
        surface = surface,
        onSurface = VwColors.Text,
        surfaceVariant = VwColors.SurfaceElevated,
        onSurfaceVariant = VwColors.TextDim,
        outline = VwColors.Border,
    )
    MaterialTheme(
        colorScheme = scheme,
        content = content,
    )
}
