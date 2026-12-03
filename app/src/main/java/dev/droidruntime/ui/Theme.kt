package dev.droidruntime.ui

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Palette {
    val Bg = Color(0xFF090C14)
    val Surface = Color(0xFF111726)
    val SurfaceHi = Color(0xFF182036)
    val Outline = Color(0x1FFFFFFF)
    val Primary = Color(0xFF8AA4FF)
    val Accent = Color(0xFF5EE0C8)
    val Good = Color(0xFF4ADE80)
    val Warn = Color(0xFFFBBF24)
    val Bad = Color(0xFFFF6B7A)
    val Muted = Color(0xFF8A93A8)
}

private val Dark = darkColorScheme(
    primary = Palette.Primary, onPrimary = Color(0xFF0A1030),
    primaryContainer = Color(0xFF23305E), onPrimaryContainer = Color(0xFFDDE4FF),
    secondary = Palette.Accent, onSecondary = Color(0xFF00201A),
    secondaryContainer = Color(0xFF113A35), onSecondaryContainer = Color(0xFFB8F5EA),
    background = Palette.Bg, onBackground = Color(0xFFE6E9F2),
    surface = Palette.Bg, onSurface = Color(0xFFE6E9F2),
    surfaceVariant = Palette.Surface, onSurfaceVariant = Palette.Muted,
    surfaceContainer = Palette.Surface, surfaceContainerHigh = Palette.SurfaceHi,
    surfaceContainerHighest = Color(0xFF1F2842), surfaceContainerLow = Color(0xFF0D1220),
    outline = Color(0xFF3A4560), outlineVariant = Palette.Outline,
    error = Palette.Bad, onError = Color(0xFF2A0008),
)

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp)

@Composable
fun DroidTheme(content: @Composable () -> Unit) {
    // Dark-first by design: a developer tool that matches Termux and Chromium DevTools.
    val base = Typography()
    MaterialTheme(
        colorScheme = Dark,
        typography = base.copy(
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            labelSmall = base.labelSmall.copy(letterSpacing = 0.6.sp),
        ),
    ) {
        // Screens draw on a custom gradient instead of a Surface, so set the default content colour here.
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content)
    }
}
