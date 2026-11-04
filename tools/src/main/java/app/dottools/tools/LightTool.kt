package app.dottools.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.sensors.rememberLux
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import kotlin.math.roundToInt

private data class LightBand(val name: String, val advice: String)

private fun band(lux: Float): LightBand = when {
    lux < 10f -> LightBand("Dark", "Too dark to read. Fine for sleeping.")
    lux < 50f -> LightBand("Dim", "Mood light. Reading here strains your eyes.")
    lux < 300f -> LightBand("Room light", "Fine for moving around, a bit low for study.")
    lux < 750f -> LightBand("Good for reading", "Comfortable for books, notes and screens.")
    lux < 2000f -> LightBand("Bright", "Great for detail work and drawing.")
    lux < 10_000f -> LightBand("Daylight", "Outdoor shade or a cloudy day.")
    else -> LightBand("Sunlight", "Direct sun. Photos need fast shutter speeds.")
}

private fun luxText(lux: Float): String = when {
    lux < 10f -> String.format(java.util.Locale.US, "%.1f", lux)
    lux < 10_000f -> "${lux.roundToInt()}"
    else -> "${(lux / 1000f).roundToInt()}K"
}

@Composable
fun LightTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val live by rememberLux()
    var held by remember { mutableStateOf<Float?>(null) }
    val lux = held ?: live
    val b = band(lux ?: 0f)
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(b.name) { if (first[0]) first[0] = false else if (held == null) Haptics.play(view, Touch.DETENT) }

    if (live == null && held == null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Label("WAITING FOR THE LIGHT SENSOR")
            Spacer(Modifier.padding(top = 8.dp))
            Body("It sits near the top of the screen. Keep it uncovered.", color = p.muted, size = 14.sp)
        }
        return
    }

    if (env.compact) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Num(luxText(lux ?: 0f), 60.sp)
                Spacer(Modifier.width(6.dp))
                Label("LUX", Modifier.padding(bottom = 10.dp), size = 14.sp)
            }
            Label(b.name, color = p.accent)
            LuxScale(lux ?: 0f, steps = 22)
            Spacer(Modifier.weight(1f))
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.padding(top = 24.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Num(luxText(lux ?: 0f), 104.sp)
            Spacer(Modifier.width(8.dp))
            Label("LUX", Modifier.padding(bottom = 18.dp), size = 16.sp)
        }
        Label(if (held != null) "HELD · ${b.name}" else b.name, color = p.accent, size = 13.sp)
        LuxScale(lux ?: 0f)
        Row(Modifier.fillMaxWidth()) {
            Label("1", Modifier.weight(1f))
            Label("100", Modifier.weight(1f))
            Label("10K", Modifier.weight(1f))
            Label("100K")
        }
        Card { Body(b.advice, size = 14.sp) }
        Card {
            Body("Point the top of the screen at the light you want to measure. The reading changes in steps; you'll feel each one.", color = p.muted, size = 14.sp)
        }
        DotButton(
            if (held == null) "Hold reading" else "Release",
            Modifier.fillMaxWidth().padding(bottom = 24.dp),
            primary = held != null,
            icon = Icons.Hold,
        ) { held = if (held == null) live else null }
    }
}
