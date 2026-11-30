package org.secondthought.skippingpebbles.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFF0A9BEB)
val Background = Color(0xFF1E2124)
val SurfaceColor = Color(0xFF272B2F)
val Muted = Color(0xFF9AA0A6)
val StartGreen = Color(0xFF2ECC71)
val EndRed = Color(0xFFE53935)

private val Scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    secondary = StartGreen,
    background = Background,
    onBackground = Color.White,
    surface = Background,
    onSurface = Color.White,
    secondaryContainer = Accent.copy(alpha = 0.35f),
    onSecondaryContainer = Color.White,
    surfaceVariant = SurfaceColor,
    onSurfaceVariant = Muted,
    surfaceContainer = SurfaceColor,
    surfaceContainerHigh = SurfaceColor,
    error = EndRed,
)

/** Always dark, matching the reference screenshots. */
@Composable
fun SkippingPebblesTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Typography, content = content)
}
