package com.dot.wall.ui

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
import com.dot.wall.R

object WallColors {
    val Black = Color(0xFF000000)
    val Card = Color(0xFF0A0A0A)
    val Elevated = Color(0xFF141416)
    val Hairline = Color(0xFF1F1F1F)       // Crisp 1dp OLED hairline
    val Divider = Color(0xFF161618)        // Subtle internal divider
    val White = Color(0xFFFFFFFF)
    val Secondary = Color(0xFF8E8E93)
    val Muted = Color(0xFF56565C)
    val Red = Color(0xFFD71921)            // Surgical Nothing Red
}

val GeistSans = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
    Font(R.font.geist_medium, FontWeight.SemiBold),
)

val GeistMono = FontFamily(
    Font(R.font.geistmono_regular, FontWeight.Normal),
    Font(R.font.geistmono_medium, FontWeight.Medium),
    Font(R.font.geistmono_medium, FontWeight.SemiBold),
)

private val WallColorScheme = darkColorScheme(
    primary = WallColors.Red,
    onPrimary = WallColors.White,
    background = WallColors.Black,
    onBackground = WallColors.White,
    surface = WallColors.Card,
    onSurface = WallColors.White,
    surfaceVariant = WallColors.Elevated,
    onSurfaceVariant = WallColors.Secondary,
    outline = WallColors.Hairline,
)

private val WallTypography = Typography(
    titleMedium = TextStyle(
        fontFamily = GeistSans,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = WallColors.White,
    ),
    bodyMedium = TextStyle(
        fontFamily = GeistSans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = WallColors.Secondary,
    ),
    labelSmall = TextStyle(
        fontFamily = GeistMono,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp,
        fontFeatureSettings = "tnum",
        color = WallColors.Secondary,
    ),
)

@Composable
fun WallTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WallColorScheme,
        typography = WallTypography,
        content = content,
    )
}
