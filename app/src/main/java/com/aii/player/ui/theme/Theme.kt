package com.aii.player.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

// Pure OLED Black (#000000) palette with color names matching actual hues
val BgDark = Color(0xFF000000)
val SurfaceDark = Color(0xFF000000)
val SurfaceHairline = Color(0xFF162030)   // Subtle 0.5dp border/divider
val AccentBlue = Color(0xFF2F8BFF)        // Primary blue accent
val AccentLightBlue = Color(0xFF5CA4FF)   // Secondary lighter blue accent
val SongBlue = Color(0xFF66B2FF)          // Readable blue for song titles
val VideoRed = Color(0xFFFF6675)          // Readable red for video titles & failure states
val HighlightRed = Color(0xFFFF334B)      // Vivid red for search match highlights
val VerifiedGreen = Color(0xFF2ED573)     // Green for verified/passed diagnostics & active links
val QualityAqua = Color(0xFF4DD8FF)       // Light blue for HI RES / HI AUDIO badges
val TextPrimary = Color(0xFFF4F7FC)       // Primary text
val TextSecondary = Color(0xFF9EACC2)     // Muted secondary text

private val AiiDarkColorScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0B2240),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = AccentLightBlue,
    onSecondary = Color(0xFF04142B),
    secondaryContainer = Color(0xFF0D2542),
    onSecondaryContainer = Color(0xFFDCEBFF),
    tertiary = AccentBlue,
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
