package app.dotpdf.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.dotpdf.R

/** Pure OLED black, graphite surfaces, crisp off-white ink, Nothing Red accent. */
object Dot {
    val Bg = Color(0xFF000000)
    val Surface = Color(0xFF141416)
    val Raise = Color(0xFF1C1C20)
    val Line = Color(0xFF28282C)
    val Fg = Color(0xFFF0F0F2)
    val Muted = Color(0xFF6E6E74)
    val Dim = Color(0xFF2C2C30)
    val Accent = Color(0xFFD71921)
    val AccentSoft = Color(0x33D71921)
    val PaperSlot = Color(0xFFE7E4DF)
    val Danger = Color(0xFFD71921)
}

val DotoFamily = FontFamily(Font(R.font.doto_bold, FontWeight.Bold))
val GeistFamily = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
    Font(R.font.geist_semibold, FontWeight.SemiBold),
)
val MonoFamily = FontFamily(
    Font(R.font.geistmono_regular, FontWeight.Normal),
    Font(R.font.geistmono_medium, FontWeight.Medium),
)

object DotType {
    /** Uppercase utility label, the Nothing way. */
    val label = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = 10.5.sp, letterSpacing = 1.4.sp, color = Dot.Muted)
    val body = TextStyle(fontFamily = GeistFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp, color = Dot.Fg)
    val small = TextStyle(fontFamily = GeistFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, color = Dot.Muted)
    val title = TextStyle(fontFamily = GeistFamily, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp, color = Dot.Fg)
    val heading = TextStyle(fontFamily = GeistFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, color = Dot.Fg)
    /** Dot-matrix: only for names and numbers. */
    val dots = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp, letterSpacing = 1.sp, color = Dot.Fg)
}

@Composable
fun DotTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Dot.Accent,
        onPrimary = Color.White,
        secondary = Dot.Accent,
        onSecondary = Color.White,
        background = Dot.Bg,
        onBackground = Dot.Fg,
        surface = Dot.Surface,
        onSurface = Dot.Fg,
        surfaceVariant = Dot.Raise,
        onSurfaceVariant = Dot.Muted,
        outline = Dot.Line,
        outlineVariant = Dot.Line,
        error = Dot.Danger,
    )
    val typography = Typography(
        bodyLarge = DotType.body,
        bodyMedium = DotType.body,
        bodySmall = DotType.small,
        titleMedium = DotType.title,
        titleLarge = DotType.heading,
        labelSmall = DotType.label,
        labelMedium = DotType.label,
        labelLarge = DotType.label,
    )
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
