package com.ytm.mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Pure AMOLED dark tokens matching YouTube Music Mobile.
 */
object YtmColors {
    val Black = Color(0xFF030303)
    val Surface = Color(0xFF121212)
    val SurfaceElevated = Color(0xFF212121)
    val SurfaceChip = Color(0xFF1F1F1F)
    val SurfaceChipHover = Color(0xFF2B2B2B)
    val White = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFAAAAAA)
    val TextMuted = Color(0xFF717171)
    val Divider = Color(0xFF262626)
    val BorderSubtle = Color(0xFF3A3A3A)
    val BrandRed = Color(0xFFFF0033)
    val Error = Color(0xFFFF6B6B)
}

private val YtmAmoledDarkColorScheme = darkColorScheme(
    primary = YtmColors.White,
    onPrimary = YtmColors.Black,
    primaryContainer = YtmColors.SurfaceElevated,
    onPrimaryContainer = YtmColors.White,
    secondary = YtmColors.TextSecondary,
    onSecondary = YtmColors.Black,
    secondaryContainer = YtmColors.SurfaceChip,
    onSecondaryContainer = YtmColors.White,
    tertiary = YtmColors.BrandRed,
    onTertiary = YtmColors.White,
    background = YtmColors.Black,
    onBackground = YtmColors.TextPrimary,
    surface = YtmColors.Black,
    onSurface = YtmColors.TextPrimary,
    surfaceVariant = YtmColors.SurfaceElevated,
    onSurfaceVariant = YtmColors.TextSecondary,
    surfaceContainerLowest = YtmColors.Black,
    surfaceContainerLow = Color(0xFF0C0C0C),
    surfaceContainer = YtmColors.Surface,
    surfaceContainerHigh = YtmColors.SurfaceChip,
    surfaceContainerHighest = YtmColors.SurfaceElevated,
    outline = YtmColors.BorderSubtle,
    outlineVariant = YtmColors.Divider,
    error = YtmColors.Error,
    onError = Color(0xFF3A0005),
)

@Composable
fun YtmTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = YtmAmoledDarkColorScheme,
        content = content,
    )
}
