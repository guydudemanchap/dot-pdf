package app.dottools.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.TimeText
import app.dottools.data.CrashLog
import app.dottools.data.Settings
import app.dottools.data.ToolId
import app.dottools.engine.CountdownTimer
import app.dottools.engine.Metronome
import app.dottools.engine.SignalAudio
import app.dottools.engine.Stopwatch
import app.dottools.engine.Trail
import app.dottools.sensors.Torch
import app.dottools.sensors.rememberHeading
import app.dottools.sensors.rememberLux
import app.dottools.sensors.rememberTilt
import app.dottools.tools.PowerTelemetry
import app.dottools.tools.WeatherCache
import app.dottools.tools.distanceText
import app.dottools.tools.one
import app.dottools.tools.pad3
import app.dottools.ui.DotButton
import app.dottools.ui.DotoFamily
import app.dottools.ui.IconTap
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Title
import app.dottools.ui.cardShape
import app.dottools.ui.isTonal
import app.dottools.ui.rememberPressScale
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private val AllTools: List<ToolId> = ToolId.entries

@Composable
fun HomeScreen(
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
    onTool: (ToolId) -> Unit,
    onSettings: () -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val crash by CrashLog.report.collectAsState()
    val tonal = isTonal()
    val shape = cardShape()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        state = gridState,
        modifier = Modifier.fillMaxSize().background(p.bg),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = navBottom + 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(2) }) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(top = 18.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text("DOT", style = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = p.fg))
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(p.accent))
                    Spacer(Modifier.width(6.dp))
                    Text("TOOLS", style = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = p.muted))
                }
                IconTap(Icons.Settings, "Settings", onClick = onSettings)
            }
        }
        if (crash != null) {
            item(span = { GridItemSpan(2) }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(p.surface)
                        .border(1.dp, p.accent, shape)
                        .padding(16.dp),
                ) {
                    Title("Crash log")
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DotButton("Copy", primary = true, icon = Icons.Copy) {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("Dot Tools crash", crash))
                            CrashLog.clear(context)
                        }
                        DotButton("Clear") { CrashLog.clear(context) }
                    }
                }
            }
        }
        items(AllTools, key = { it.name }) { id ->
            ToolTile(id, tonal) { onTool(id) }
        }
    }
}

@Composable
private fun ToolTile(id: ToolId, tonal: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val shape = cardShape()
    val interaction = remember { MutableInteractionSource() }
    val press = rememberPressScale(interaction)

    // Collect each tool's flows once for both active indicator and live tile readout.
    when (id) {
        ToolId.TORCH -> {
            val on by Torch.on.collectAsState()
            val glyphOn by Torch.glyphOn.collectAsState()
            val sig by Torch.signal.collectAsState()
            val audio by SignalAudio.activeMode.collectAsState()
            val active = on || glyphOn || sig != null || audio == SignalAudio.Mode.BUZZER
            TileShell(id, active, tonal, shape, interaction, press, onClick) {
                Num(if (active) "ON" else "OFF", 30.sp, color = if (active) p.accent else p.fg)
            }
        }
        ToolId.WHISTLE -> {
            val mode by SignalAudio.activeMode.collectAsState()
            val active = mode != null && mode != SignalAudio.Mode.BUZZER
            TileShell(id, active, tonal, shape, interaction, press, onClick) {
                if (active) Num("ON", 30.sp, color = p.accent)
                else Label("FOX-40 · EJECT", color = p.fg)
            }
        }
        ToolId.METRONOME -> {
            val bpm by Metronome.bpm.collectAsState()
            val on by Metronome.running.collectAsState()
            TileShell(id, on, tonal, shape, interaction, press, onClick) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Num("$bpm", 30.sp, color = if (on) p.accent else p.fg)
                    Spacer(Modifier.width(4.dp))
                    Label("BPM", Modifier.padding(bottom = 5.dp))
                }
            }
        }
        ToolId.TIMER -> {
            val t by CountdownTimer.state.collectAsState()
            val running = t.phase == CountdownTimer.Phase.RUNNING
            val active = running || t.phase == CountdownTimer.Phase.RINGING
            val now by produceState(System.currentTimeMillis(), running) {
                while (running) {
                    value = System.currentTimeMillis()
                    delay(250)
                }
            }
            TileShell(id, active, tonal, shape, interaction, press, onClick) {
                when (t.phase) {
                    CountdownTimer.Phase.IDLE -> Label(TimeText.short(t.duration).uppercase(), color = p.fg)
                    CountdownTimer.Phase.RINGING -> Num("00:00", 30.sp, color = p.accent)
                    CountdownTimer.Phase.PAUSED -> Num(TimeText.countdown(t.remaining), 30.sp, color = p.muted)
                    CountdownTimer.Phase.RUNNING -> Num(TimeText.countdown(t.left(now)), 30.sp, color = p.accent)
                }
            }
        }
        ToolId.STOPWATCH -> {
            val sw by Stopwatch.state.collectAsState()
            val running = sw.running
            val now by produceState(SystemClock.elapsedRealtime(), running) {
                value = SystemClock.elapsedRealtime()
                while (running) {
                    delay(250)
                    value = SystemClock.elapsedRealtime()
                }
            }
            TileShell(id, running, tonal, shape, interaction, press, onClick) {
                if (sw.idle) Label("00:00.0", color = p.fg)
                else Num(TimeText.stopwatch(sw.elapsed(now)).first, 30.sp, color = if (running) p.accent else p.fg)
            }
        }
        ToolId.TRAIL -> {
            val t by Trail.state.collectAsState()
            TileShell(id, t.recording, tonal, shape, interaction, press, onClick) {
                if (t.points.size > 1) Num(distanceText(t.distance.toFloat()), 30.sp, color = if (t.recording) p.accent else p.fg)
                else Label(if (t.recording) "REC" else "TRACK", color = if (t.recording) p.accent else p.fg)
            }
        }
        ToolId.COMPASS -> {
            val h by rememberHeading()
            TileShell(id, false, tonal, shape, interaction, press, onClick) {
                Num(h?.let { "${pad3(it.degrees)}°" } ?: "—", 30.sp)
            }
        }
        ToolId.LEVEL -> {
            val t by rememberTilt()
            TileShell(id, false, tonal, shape, interaction, press, onClick) {
                Num(t?.let { "${one(it.total)}°" } ?: "—", 30.sp)
            }
        }
        ToolId.LIGHT -> {
            val l by rememberLux()
            TileShell(id, false, tonal, shape, interaction, press, onClick) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Num(l?.roundToInt()?.toString() ?: "—", 30.sp)
                    Spacer(Modifier.width(4.dp))
                    Label("LUX", Modifier.padding(bottom = 5.dp))
                }
            }
        }
        ToolId.COUNTER -> {
            val c by Settings.counter.collectAsState()
            TileShell(id, false, tonal, shape, interaction, press, onClick) {
                Num("$c", 30.sp)
            }
        }
        ToolId.GPS -> {
            val places by Settings.places.collectAsState()
            TileShell(id, false, tonal, shape, interaction, press, onClick) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Num("${places.size}", 30.sp)
                    Spacer(Modifier.width(4.dp))
                    Label("SPOTS", Modifier.padding(bottom = 5.dp))
                }
            }
        }
        ToolId.TUNER -> {
            val a4 by Settings.a4.collectAsState()
            TileShell(id, false, tonal, shape, interaction, press, onClick) {
                Label("A4 · $a4 HZ", color = p.fg)
            }
        }
        ToolId.POWER -> {
            val watts by produceState<Float?>(null) {
                while (true) {
                    value = PowerTelemetry.sample(context).watts
                    delay(2000L)
                }
            }
            val w = watts
            TileShell(id, false, tonal, shape, interaction, press, onClick) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Num(w?.let { String.format(java.util.Locale.US, "%.1f", abs(it)) } ?: "—", 30.sp, color = if (w != null && w > 0.3f) p.fg else p.muted)
                    Spacer(Modifier.width(4.dp))
                    Label("W", Modifier.padding(bottom = 5.dp))
                }
            }
        }
        ToolId.WEATHER -> {
            val cached = remember { WeatherCache.load(context) }
            TileShell(id, false, tonal, shape, interaction, press, onClick) {
                if (cached != null) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Num("${cached.tempC.roundToInt()}°", 30.sp)
                        Spacer(Modifier.width(4.dp))
                        Label("C", Modifier.padding(bottom = 5.dp))
                    }
                } else {
                    Label("°C · AQI", color = p.fg)
                }
            }
        }
        ToolId.SUN -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("SUN · MOON", color = p.fg) }
        ToolId.SOUND -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("DB SPL", color = p.fg) }
        ToolId.RULER -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("MM · IN", color = p.fg) }
        ToolId.CONVERTER -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("LAKH · BIGHA", color = p.fg) }
        ToolId.FIELD -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("µT · STUD", color = p.fg) }
        ToolId.SEISMO -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("M/S²", color = p.fg) }
        ToolId.RPM -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("60–3600", color = p.fg) }
        ToolId.LOUPE -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("3.5× · 10×", color = p.fg) }
        ToolId.SPECTRUM -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("32-BAND FFT", color = p.fg) }
        ToolId.CHROMA -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("#HEX · CCT", color = p.fg) }
        ToolId.TONE -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("20–20K HZ", color = p.fg) }
        ToolId.PROTRACTOR -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("0°–180° · %", color = p.fg) }
        ToolId.PING -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("DBM · MS", color = p.fg) }
        ToolId.FLUXMAP -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("2D X-RAY", color = p.fg) }
        ToolId.SPEED -> TileShell(id, false, tonal, shape, interaction, press, onClick) { Label("GPS · RADAR", color = p.fg) }
    }
}

@Composable
private fun TileShell(
    id: ToolId,
    active: Boolean,
    tonal: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    interaction: MutableInteractionSource,
    press: Float,
    onClick: () -> Unit,
    value: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    val borderMod = when {
        active -> Modifier.border(1.dp, p.accent.copy(alpha = if (tonal) 0.55f else 1f), shape)
        tonal -> Modifier
        else -> Modifier.border(1.dp, p.line, shape)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1.1f)
            .scale(press)
            .clip(shape)
            .background(p.surface)
            .then(borderMod)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.of(id), null, tint = if (active) p.accent else p.fg, modifier = Modifier.size(22.dp))
            Spacer(Modifier.weight(1f))
            if (active) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(p.accent))
                Spacer(Modifier.width(6.dp))
            }
            Label(id.title, color = if (active) p.fg else p.muted)
        }
        value()
    }
}
