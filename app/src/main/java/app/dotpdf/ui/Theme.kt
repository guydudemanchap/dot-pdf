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
import app.dotpdf.data.Accent as AccentChoice
import app.dotpdf.data.Ground
import app.dotpdf.data.Look

/**
 * Black base, warm hairlines, one accent. The ground and the accent follow Settings;
 * they are read fresh each time, so a change redraws every screen at once.
 */
object Dot {
    private val charcoal: Boolean get() = Look.style.ground == Ground.CHARCOAL

    val Bg: Color get() = if (charcoal) Color(0xFF131211) else Color(0xFF000000)
    val Surface: Color get() = if (charcoal) Color(0xFF1B1A18) else Color(0xFF0C0B0A)
    val Raise: Color get() = if (charcoal) Color(0xFF242220) else Color(0xFF161412)
    val Line: Color get() = if (charcoal) Color(0xFF363330) else Color(0xFF2A2622)
    val Dim: Color get() = if (charcoal) Color(0xFF48433E) else Color(0xFF2B2724)
    val Fg = Color(0xFFECE8E3)
    val Muted = Color(0xFF8F8881)
    val Accent: Color get() = Color(Look.style.accent.argb)
    val AccentSoft: Color get() = Accent.copy(alpha = 0.2f)

    /** Highlights and handles drawn on a page. A white accent would vanish on white paper, so it turns grey there. */
    val PageMark: Color get() = if (Look.style.accent == AccentChoice.WHITE) Color(0xFF9A948D) else Accent
    val PaperSlot = Color(0xFFE7E4DF)
    val Danger = Color(0xFFE5484D)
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
        onPrimary = Color.Black,
        secondary = Dot.Accent,
        onSecondary = Color.Black,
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
