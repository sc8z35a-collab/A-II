package com.aii.player.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Consistent Blue + Pure OLED Black palette (minimizes AMOLED power draw on POCO F7)
val BgDark = Color(0xFF000000)
val SurfaceDark = Color(0xFF0A101A)
val SurfaceVariantDark = Color(0xFF121C2B)
val AccentCyan = Color(0xFF2F8BFF)       // Primary unified blue
val AccentRose = Color(0xFF5CA4FF)       // Secondary lighter blue (unified blue palette)
val VerifiedTeal = Color(0xFF2F8BFF)     // Unified blue verdict accent
val FailMuted = Color(0xFF8C9BB0)
val TextPrimary = Color(0xFFF2F6FC)
val TextSecondary = Color(0xFF8D9CB2)

private val AiiDarkColorScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0F294A),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = AccentRose,
    onSecondary = Color(0xFF04142B),
    secondaryContainer = Color(0xFF132E52),
    onSecondaryContainer = Color(0xFFDCEBFF),
    tertiary = AccentCyan,
    onTertiary = Color(0xFFFFFFFF),
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    outline = Color(0xFF20324D)
)

@Composable
fun AiiPlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AiiDarkColorScheme,
        content = content
    )
}
