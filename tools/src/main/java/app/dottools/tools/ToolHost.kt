package app.dottools.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.ToolId
import app.dottools.ui.Body
import app.dottools.ui.DotButton
import app.dottools.ui.LocalPalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Where a tool is being shown. In the app it can ask for permissions itself; in the edge panel
 * it hands off to the app instead, because only an open app can show Android's permission prompt.
 */
class ToolEnv(
    val compact: Boolean,
    val edgeOnRight: Boolean = false,
    val requestPermissions: ((Array<String>) -> Unit)? = null,
    val openInApp: () -> Unit = {},
    /** Called just before a tool hands off to another app (a share sheet), so the panel can get out of the way. */
    val onLeave: () -> Unit = {},
)

@Composable
fun ToolContent(id: ToolId, env: ToolEnv, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        when (id) {
            ToolId.COMPASS -> CompassTool(env)
            ToolId.LEVEL -> LevelTool(env)
            ToolId.TORCH -> TorchTool(env)
            ToolId.GPS -> GpsTool(env)
            ToolId.TRAIL -> TrailTool(env)
            ToolId.SUN -> SunTool(env)
            ToolId.SOUND -> SoundTool(env)
            ToolId.LIGHT -> LightTool(env)
            ToolId.RULER -> RulerTool(env)
            ToolId.COUNTER -> CounterTool(env)
            ToolId.TIMER -> TimerTool(env)
            ToolId.STOPWATCH -> StopwatchTool(env)
            ToolId.METRONOME -> MetronomeTool(env)
            ToolId.TUNER -> TunerTool(env)
            ToolId.CONVERTER -> ConverterTool(env)
            ToolId.WHISTLE -> WhistleTool(env)
            ToolId.FIELD -> FieldTool(env)
            ToolId.SEISMO -> SeismoTool(env)
            ToolId.RPM -> RpmTool(env)
            ToolId.POWER -> PowerTool(env)
            ToolId.LOUPE -> LoupeTool(env)
            ToolId.SPECTRUM -> SpectrumTool(env)
            ToolId.WEATHER -> WeatherTool(env)
            ToolId.CHROMA -> ChromaTool(env)
            ToolId.TONE -> ToneTool(env)
            ToolId.PROTRACTOR -> ProtractorTool(env)
            ToolId.PING -> PingTool(env)
            ToolId.FLUXMAP -> FluxMapTool(env)
            ToolId.SPEED -> SpeedTool(env)
        }
    }
}

/** Shown in place of a tool that needs a permission. One button, no dialog of our own. */
@Composable
fun NeedsPermission(text: String, env: ToolEnv, permissions: Array<String>) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Body(text, color = LocalPalette.current.muted, modifier = Modifier.fillMaxWidth(), size = if (env.compact) 14.sp else 15.sp)
        val ask = env.requestPermissions
        if (ask != null) {
            DotButton("Allow", primary = true) { ask(permissions) }
        } else {
            DotButton("Open Dot Tools", primary = true) { env.openInApp() }
        }
    }
}

fun pad3(deg: Float): String = ((deg.roundToInt() % 360 + 360) % 360).toString().padStart(3, '0')

fun cardinal(deg: Float): String {
    val names = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    return names[(((deg + 22.5f) % 360f + 360f) % 360f / 45f).toInt().coerceIn(0, 7)]
}

fun one(v: Float): String = String.format(Locale.US, "%.1f", v)

fun signed(v: Float): String = (if (v >= 0) "+" else "−") + one(abs(v))

fun coord(v: Double, pos: String, neg: String): String =
    String.format(Locale.US, "%.5f° %s", abs(v), if (v >= 0) pos else neg)

fun distanceText(m: Float): String = when {
    m < 1000f -> "${m.roundToInt()} M"
    m < 100_000f -> "${one(m / 1000f)} KM"
    else -> "${(m / 1000f).roundToInt()} KM"
}

