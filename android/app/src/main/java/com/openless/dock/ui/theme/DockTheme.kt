package com.openless.dock.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * OpenLess-owned semantic design tokens matching the Windows OpenLess Dock v0.1.0 aesthetic:
 * crisp matte light canvas, 1dp hairline cards, Cobalt primary accent, zero decorative bloat.
 */
object DockTokens {
    val Canvas = Color(0xFFF6F7FA)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceSubtle = Color(0xFFF0F3F8)
    val Border = Color(0xFFE2E7F0)
    val InkPrimary = Color(0xFF0F172A)
    val InkSecondary = Color(0xFF526074)
    val InkMuted = Color(0xFF8391A6)

    val Accent = Color(0xFF1D63ED)
    val AccentSoft = Color(0xFFEBF2FE)
    val Success = Color(0xFF0E9F6E)
    val SuccessSoft = Color(0xFFE8F8F2)
    val Warning = Color(0xFFD97706)
    val WarningSoft = Color(0xFFFEF4E6)
    val Danger = Color(0xFFE11D48)

    val DockShell = Color(0xFF16181E)
}

private val DockLightScheme = lightColorScheme(
    primary = DockTokens.Accent,
    onPrimary = Color.White,
    primaryContainer = DockTokens.AccentSoft,
    onPrimaryContainer = DockTokens.Accent,
    background = DockTokens.Canvas,
    onBackground = DockTokens.InkPrimary,
    surface = DockTokens.Surface,
    onSurface = DockTokens.InkPrimary,
    surfaceVariant = DockTokens.SurfaceSubtle,
    onSurfaceVariant = DockTokens.InkSecondary,
    outline = DockTokens.Border,
)

private val DockTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Normal,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
    ),
)

@Composable
fun OpenLessDockTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DockLightScheme,
        typography = DockTypography,
        content = content,
    )
}
