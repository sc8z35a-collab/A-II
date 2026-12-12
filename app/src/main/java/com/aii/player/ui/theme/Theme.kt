package com.aii.player.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

// Pure zero-emission OLED Black (#000000) palette for POCO F7 AMOLED
val BgDark = Color(0xFF000000)
val SurfaceDark = Color(0xFF000000)
val SurfaceVariantDark = Color(0xFF000000)
val SurfaceHairline = Color(0xFF162030)  // Ultra-subtle 0.5dp border/divider only
val AccentCyan = Color(0xFF2F8BFF)       // Primary unified blue accent
val AccentRose = Color(0xFF5CA4FF)       // Secondary lighter blue accent
val SongBlue = Color(0xFF66B2FF)         // High-contrast readable blue for song text
val VideoRed = Color(0xFFFF6675)         // High-contrast readable red for video text
val HighlightRed = Color(0xFFFF334B)     // Vivid red for search match highlights
val VerifiedTeal = Color(0xFF2F8BFF)     // Unified blue verdict accent
val QualityAqua = Color(0xFF4DD8FF)      // Crisp light blue for HI RES / HI AUDIO badges
val FailMuted = Color(0xFFFF6675)
val TextPrimary = Color(0xFFF4F7FC)      // Crisp readable white for settings & chrome
val TextSecondary = Color(0xFF9EACC2)

private val AiiDarkColorScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0B2240),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = AccentRose,
    onSecondary = Color(0xFF04142B),
    secondaryContainer = Color(0xFF0D2542),
    onSecondaryContainer = Color(0xFFDCEBFF),
    tertiary = AccentCyan,
    onTertiary = Color(0xFFFFFFFF),
    background = BgDark,
    onBackground = TextPrimary,
    surface = BgDark,
    onSurface = TextPrimary,
    surfaceVariant = BgDark,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = BgDark,
    surfaceContainerLow = BgDark,
    surfaceContainer = BgDark,
    surfaceContainerHigh = BgDark,
    surfaceContainerHighest = BgDark,
    outline = SurfaceHairline
)

@Composable
fun AiiPlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AiiDarkColorScheme
    ) {
        CompositionLocalProvider(LocalContentColor provides TextPrimary) {
            content()
        }
    }
}
