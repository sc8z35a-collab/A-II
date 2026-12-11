package com.aii.player.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF0B0D12)
val SurfaceDark = Color(0xFF141822)
val SurfaceVariantDark = Color(0xFF1E2433)
val AccentCyan = Color(0xFF4CC9F0)
val AccentRose = Color(0xFFF72585)
val VerifiedTeal = Color(0xFF2EC4B6)
val TextPrimary = Color(0xFFF2F5FA)
val TextSecondary = Color(0xFF9BA6B8)

private val AiiDarkColorScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF05131A),
    primaryContainer = Color(0xFF123244),
    onPrimaryContainer = Color(0xFFD2F3FF),
    secondary = AccentRose,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF45142C),
    onSecondaryContainer = Color(0xFFFFD8E8),
    tertiary = VerifiedTeal,
    onTertiary = Color(0xFF04201E),
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    outline = Color(0xFF2E374B)
)

@Composable
fun AiiPlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AiiDarkColorScheme,
        content = content
    )
}
