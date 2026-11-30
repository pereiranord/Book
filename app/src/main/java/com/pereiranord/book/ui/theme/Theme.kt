package com.pereiranord.book.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object BookColors {
    val Background = Color(0xFF0B0F17)
    val Surface = Color(0xFF121826)
    val SurfaceHigh = Color(0xFF1A2233)
    val SurfaceHighest = Color(0xFF232D42)
    val Blue = Color(0xFF3D8BFF)
    val BlueSoft = Color(0xFF8DB9FF)
    val BlueDeep = Color(0xFF173A73)
    val Text = Color(0xFFE6EAF2)
    val TextMuted = Color(0xFF94A0B8)
    val Outline = Color(0xFF2A3446)
    val Danger = Color(0xFFFF6B6B)
    val Warning = Color(0xFFFFC857)
    val Success = Color(0xFF4CD08A)

    val KindPhoto = Color(0xFF3D8BFF)
    val KindVideo = Color(0xFF9B7BFF)
    val KindDoc = Color(0xFF4CD08A)
    val KindAudio = Color(0xFFFFB547)
    val KindOther = Color(0xFF94A0B8)
}

private val scheme = darkColorScheme(
    primary = BookColors.Blue,
    onPrimary = Color.White,
    primaryContainer = BookColors.BlueDeep,
    onPrimaryContainer = BookColors.BlueSoft,
    secondary = BookColors.BlueSoft,
    onSecondary = BookColors.Background,
    secondaryContainer = BookColors.SurfaceHighest,
    onSecondaryContainer = BookColors.Text,
    background = BookColors.Background,
    onBackground = BookColors.Text,
    surface = BookColors.Background,
    onSurface = BookColors.Text,
    surfaceVariant = BookColors.SurfaceHigh,
    onSurfaceVariant = BookColors.TextMuted,
    surfaceContainerLowest = BookColors.Background,
    surfaceContainerLow = BookColors.Surface,
    surfaceContainer = BookColors.Surface,
    surfaceContainerHigh = BookColors.SurfaceHigh,
    surfaceContainerHighest = BookColors.SurfaceHighest,
    outline = BookColors.Outline,
    outlineVariant = BookColors.Outline,
    error = BookColors.Danger,
    onError = Color.White,
    errorContainer = Color(0xFF3A1518),
    onErrorContainer = BookColors.Danger,
)

private val typography = Typography().let { t ->
    t.copy(
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun BookTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
