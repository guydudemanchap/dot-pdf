package app.glyph4a.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.R

/**
 * Nothing OS Swiss Industrial + Apple HIG Pure OLED design tokens for Glyph (4a).
 * Zero gradients, zero drop-shadows, zero neon borders.
 * Nothing Red (#D71921) is reserved strictly for active live states, Stop/Off controls, and selected radio dots.
 */
object GlyphTokens {
    val Bg = Color(0xFF000000)
    val Card = Color(0xFF141416)
    val Hairline = Color(0xFF1D1D21)
    val Pill = Color(0xFF1C1C1F)
    val PillBorder = Color(0xFF28282D)
    val Ink = Color(0xFFF5F5F7)
    val Muted = Color(0xFF8E8E93)
    val Subtle = Color(0xFF56565C)
    val Red = Color(0xFFD71921)
    val RedDim = Color(0xFF2B1113)
    val LedOff = Color(0xFF1E1E22)

    val CardRadius = 24.dp
    val InnerRadius = 16.dp
    val PillRadius = 999.dp

    /** Calibrated 6-level monochrome luminance for the on-screen A1–A6 hardware twin (0 = off .. 5 = full white). */
    fun ledColor(level: Int): Color = when (level.coerceIn(0, 5)) {
        0 -> LedOff
        1 -> Color(0xFF3E3E44)
        2 -> Color(0xFF6B6B73)
        3 -> Color(0xFF9E9EA6)
        4 -> Color(0xFFD1D1D6)
        else -> Color(0xFFFFFFFF)
    }

    /** Continuous 12-bit (0..4000) hardware luminance color so phosphor melt renders smoothly on-screen. */
    fun ledColorHw(hw: Int): Color {
        val v = hw.coerceIn(0, 4000)
        if (v <= 25) return LedOff
        val t = (v / 4000f).coerceIn(0f, 1f)
        // Perceptual gamma lift so low phosphor melt tail remains subtly visible on OLED
        val p = kotlin.math.sqrt(t)
        val r = 0x1E + ((0xFF - 0x1E) * p).toInt()
        val g = 0x1E + ((0xFF - 0x1E) * p).toInt()
        val b = 0x22 + ((0xFF - 0x22) * p).toInt()
        return Color(r, g, b)
    }
}

val GeistSans = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
)

val GeistMono = FontFamily(
    Font(R.font.geistmono_regular, FontWeight.Normal),
    Font(R.font.geistmono_medium, FontWeight.Medium),
)

val MonoTelemetryStyle = TextStyle(
    fontFamily = GeistMono,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontFeatureSettings = "tnum",
)

private val GlyphColorScheme = darkColorScheme(
    primary = GlyphTokens.Ink,
    onPrimary = GlyphTokens.Bg,
    secondary = GlyphTokens.Muted,
    onSecondary = GlyphTokens.Bg,
    error = GlyphTokens.Red,
    onError = Color.White,
    background = GlyphTokens.Bg,
    onBackground = GlyphTokens.Ink,
    surface = GlyphTokens.Card,
    onSurface = GlyphTokens.Ink,
    surfaceVariant = GlyphTokens.Pill,
    onSurfaceVariant = GlyphTokens.Muted,
    outline = GlyphTokens.Hairline,
)

private val GlyphTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = GeistSans,
        fontWeight = FontWeight.Medium,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = GeistSans,
        fontWeight = FontWeight.Medium,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = GeistSans,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = GeistSans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = GeistSans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = GeistMono,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.6.sp,
        fontFeatureSettings = "tnum",
    ),
)

@Composable
fun Glyph4aTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GlyphColorScheme,
        typography = GlyphTypography,
        content = content,
    )
}
