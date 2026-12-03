package dev.droidruntime.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Semantic status colours, tuned separately for dark and light themes. */
@Immutable
data class StatusColors(val good: Color, val warn: Color, val bad: Color, val info: Color, val neutral: Color)

private val DarkStatus = StatusColors(Color(0xFF4ADE80), Color(0xFFFBBF24), Color(0xFFFF6B7A), Color(0xFF8AA4FF), Color(0xFF8A93A8))
private val LightStatus = StatusColors(Color(0xFF15803D), Color(0xFFB45309), Color(0xFFC62828), Color(0xFF3B5BDB), Color(0xFF5F6675))

val LocalStatusColors = staticCompositionLocalOf { DarkStatus }

private val Dark = darkColorScheme(
    primary = Color(0xFF8AA4FF), onPrimary = Color(0xFF0A1030),
    primaryContainer = Color(0xFF23305E), onPrimaryContainer = Color(0xFFDDE4FF),
    secondary = Color(0xFF5EE0C8), onSecondary = Color(0xFF00201A),
    secondaryContainer = Color(0xFF1D2A44), onSecondaryContainer = Color(0xFFDDE4FF),
    background = Color(0xFF0B0F18), onBackground = Color(0xFFE6E9F2),
    surface = Color(0xFF0B0F18), onSurface = Color(0xFFE6E9F2),
    surfaceVariant = Color(0xFF1A2133), onSurfaceVariant = Color(0xFF9AA3B8),
    surfaceContainerLowest = Color(0xFF080B12), surfaceContainerLow = Color(0xFF111726),
    surfaceContainer = Color(0xFF151C2D), surfaceContainerHigh = Color(0xFF1A2236), surfaceContainerHighest = Color(0xFF212A40),
    outline = Color(0xFF3A4560), outlineVariant = Color(0xFF232C42),
    error = Color(0xFFFF6B7A), onError = Color(0xFF2A0008),
)

private val Light = lightColorScheme(
    primary = Color(0xFF3B5BDB), onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE4FF), onPrimaryContainer = Color(0xFF0A1A5C),
    secondary = Color(0xFF0E7C6B), secondaryContainer = Color(0xFFE3E8F7), onSecondaryContainer = Color(0xFF1A2450),
    background = Color(0xFFF6F7FB), onBackground = Color(0xFF151A26),
    surface = Color(0xFFF6F7FB), onSurface = Color(0xFF151A26),
    surfaceVariant = Color(0xFFE6E9F2), onSurfaceVariant = Color(0xFF555D70),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF0F2F8), surfaceContainerHigh = Color(0xFFE9ECF4), surfaceContainerHighest = Color(0xFFE2E6F0),
    outline = Color(0xFF8A92A6), outlineVariant = Color(0xFFDDE1EB),
    error = Color(0xFFC62828),
)

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp)

/** Dark-first: dark unless the system is set to light. */
@Composable
fun DroidTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = base.copy(
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        ),
    ) {
        CompositionLocalProvider(
            LocalStatusColors provides if (dark) DarkStatus else LightStatus,
            LocalContentColor provides MaterialTheme.colorScheme.onBackground,
            content = content,
        )
    }
}
