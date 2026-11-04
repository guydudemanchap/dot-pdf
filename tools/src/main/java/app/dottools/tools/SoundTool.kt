package app.dottools.tools

import android.Manifest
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Settings
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberSound
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import kotlin.math.roundToInt

private fun band(db: Float): String = when {
    db < 40f -> "Quiet"
    db < 60f -> "Calm room"
    db < 70f -> "Talking"
    db < 85f -> "Busy street"
    db < 100f -> "Harmful over time"
    else -> "Harmful"
}

@Composable
fun SoundTool(env: ToolEnv) {
    val mic = rememberGranted(Manifest.permission.RECORD_AUDIO)
    if (!mic) {
        NeedsPermission(
            "The sound meter needs the microphone. Nothing is recorded or saved; it only measures loudness.",
            env,
            arrayOf(Manifest.permission.RECORD_AUDIO),
        )
        return
    }
    val p = LocalPalette.current
    var reset by rememberSaveable { mutableIntStateOf(0) }
    val reading by rememberSound(active = true, resetKey = reset)
    val offset by Settings.soundOffset.collectAsState()
    val r = reading
    val db = r?.db ?: 0f
    val loud = db >= 85f

    if (env.compact) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Num(if (r == null) "—" else "${db.roundToInt()}", 60.sp, color = if (loud) p.accent else p.fg)
                Spacer(Modifier.width(6.dp))
                Label("DB", Modifier.padding(bottom = 10.dp), size = 14.sp)
            }
            Label(if (r == null) "LISTENING" else band(db), color = if (loud) p.accent else p.muted)
            DotHistory(r?.history ?: emptyList(), columns = 24, rows = 8)
            Spacer(Modifier.weight(1f))
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.padding(top = 12.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Num(if (r == null) "—" else "${db.roundToInt()}", 104.sp, color = if (loud) p.accent else p.fg)
            Spacer(Modifier.width(8.dp))
            Label("DB", Modifier.padding(bottom = 18.dp), size = 16.sp)
        }
        Label(if (r == null) "LISTENING" else band(db), color = if (loud) p.accent else p.muted, size = 13.sp)
        DotHistory(r?.history ?: emptyList())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(Modifier.weight(1f)) {
                Label("PEAK")
                Num(if (r == null) "—" else "${r.peak.roundToInt()}", 28.sp)
            }
            Card(Modifier.weight(1f)) {
                Label("AVERAGE")
                Num(if (r == null) "—" else "${r.average.roundToInt()}", 28.sp)
            }
        }
        Card {
            Body("An estimate from the phone's microphone, good to a few dB. Sounds above 85 dB can harm hearing with long exposure.", size = 14.sp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Label("CALIBRATION")
                Label("${if (offset >= 0) "+" else "−"}${kotlin.math.abs(offset).roundToInt()} DB", color = p.fg)
            }
            DotButton("", icon = Icons.Minus, touch = Touch.TICK) { Settings.setSoundOffset((offset - 1f).coerceIn(-20f, 20f)) }
            DotButton("", icon = Icons.Plus, touch = Touch.TICK) { Settings.setSoundOffset((offset + 1f).coerceIn(-20f, 20f)) }
        }
        DotButton("Reset peak and average", Modifier.fillMaxWidth().padding(bottom = 24.dp), icon = Icons.Reset) { reset++ }
    }
}
