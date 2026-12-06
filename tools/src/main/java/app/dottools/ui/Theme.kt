package app.dottools.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.dottools.R
import app.dottools.data.Accent
import app.dottools.data.Ground
import app.dottools.data.Numerals
import app.dottools.data.Settings
import app.dottools.data.SurfaceStyle
import app.dottools.data.ThemeMode
import app.dottools.data.ToolStyle

data class Palette(
    val bg: Color,
    val surface: Color,
    val raise: Color,
    val line: Color,
    val fg: Color,
    val muted: Color,
    val dim: Color,
    val accent: Color,
    val isDay: Boolean = false,
) {
    val onAccent: Color get() = if (accent.luminance() < 0.25f) Color.White else Color.Black
}

private val NightTonalBlack = Palette(
    bg = Color(0xFF000000),
    surface = Color(0xFF131416),
    raise = Color(0xFF1C1E22),
    line = Color(0xFF282B30),
    fg = Color(0xFFF0F0F2),
    muted = Color(0xFF8E9198),
    dim = Color(0xFF3A3D44),
    accent = Color(0xFFD71921),
    isDay = false,
)

private val NightTonalCharcoal = Palette(
    bg = Color(0xFF0E0F11),
    surface = Color(0xFF181A1E),
    raise = Color(0xFF22252A),
    line = Color(0xFF30333A),
    fg = Color(0xFFF0F0F2),
    muted = Color(0xFF9699A0),
    dim = Color(0xFF42454D),
    accent = Color(0xFFD71921),
    isDay = false,
)

private val NightFramedBlack = Palette(
    bg = Color(0xFF000000),
    surface = Color(0xFF0C0B0A),
    raise = Color(0xFF161412),
    line = Color(0xFF2A2622),
    fg = Color(0xFFF0F0F2),
    muted = Color(0xFF8F8881),
    dim = Color(0xFF3A3531),
    accent = Color(0xFFD71921),
    isDay = false,
)

private val NightFramedCharcoal = Palette(
    bg = Color(0xFF131211),
    surface = Color(0xFF1B1A18),
    raise = Color(0xFF242220),
    line = Color(0xFF363330),
    fg = Color(0xFFF0F0F2),
    muted = Color(0xFF9C958D),
    dim = Color(0xFF48433E),
    accent = Color(0xFFD71921),
    isDay = false,
)

private val DayPalette = Palette(
    bg = Color(0xFFF4F4F2),
    surface = Color(0xFFFFFFFF),
    raise = Color(0xFFEAEAE6),
    line = Color(0xFFDADAD4),
    fg = Color(0xFF0D0E10),
    muted = Color(0xFF60646A),
    dim = Color(0xFFC5C5BF),
    accent = Color(0xFFD71921),
    isDay = true,
)

fun ToolStyle.palette(): Palette {
    val base = when {
        mode == ThemeMode.DAY -> DayPalette
        surface == SurfaceStyle.TONAL && ground == Ground.BLACK -> NightTonalBlack
        surface == SurfaceStyle.TONAL -> NightTonalCharcoal
        ground == Ground.BLACK -> NightFramedBlack
        else -> NightFramedCharcoal
    }
    val resolvedAccent = if (mode == ThemeMode.DAY && accent == Accent.WHITE) Color(0xFF16181B) else Color(accent.argb)
    return base.copy(accent = resolvedAccent)
}

val LocalStyle = staticCompositionLocalOf { ToolStyle() }
val LocalPalette = staticCompositionLocalOf { NightTonalBlack }

val DotoFamily = FontFamily(Font(R.font.doto_bold, FontWeight.Bold))
val GeistFamily = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
)
val MonoFamily = FontFamily(
    Font(R.font.geistmono_regular, FontWeight.Normal),
    Font(R.font.geistmono_medium, FontWeight.Medium),
)

@Composable
fun DotToolsTheme(content: @Composable () -> Unit) {
    val style by Settings.style.collectAsState()
    val palette = remember(style) { style.palette() }
    val colors = if (palette.isDay) {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.bg,
            onBackground = palette.fg,
            surface = palette.surface,
            onSurface = palette.fg,
        )
    } else {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.bg,
            onBackground = palette.fg,
            surface = palette.surface,
            onSurface = palette.fg,
        )
    }
    CompositionLocalProvider(LocalStyle provides style, LocalPalette provides palette) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}

/** Numbers: dot-matrix or plain, as the style says. */
@Composable
fun numStyle(size: TextUnit, color: Color = LocalPalette.current.fg): TextStyle {
    val s = LocalStyle.current
    return if (s.numerals == Numerals.DOTS) {
        TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = size, letterSpacing = 0.5.sp, color = color)
    } else {
        TextStyle(
            fontFamily = GeistFamily, fontWeight = FontWeight.Normal, fontSize = size * 0.92f,
            letterSpacing = (-0.6).sp, color = color, fontFeatureSettings = "tnum",
        )
    }
}

@Composable
fun Num(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = LocalPalette.current.fg) {
    Text(text, modifier = modifier, style = numStyle(size, color), maxLines = 1)
}

/** Small uppercase mono label. */
@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.muted, size: TextUnit = 11.sp) {
    Text(
        text.uppercase(), modifier = modifier, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = size, letterSpacing = 1.5.sp, color = color),
    )
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.fg, size: TextUnit = 15.sp) {
    Text(
        text, modifier = modifier,
        style = TextStyle(fontFamily = GeistFamily, fontWeight = FontWeight.Normal, fontSize = size, lineHeight = size * 1.42f, color = color),
    )
}

@Composable
fun Title(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.fg) {
    Text(
        text, modifier = modifier, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontFamily = GeistFamily, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = color),
    )
}
