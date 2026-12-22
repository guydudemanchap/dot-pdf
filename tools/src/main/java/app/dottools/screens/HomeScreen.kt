package app.dottools.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import androidx.compose.runtime.produceState
import app.dottools.core.TimeText
import app.dottools.data.Accent
import app.dottools.engine.CountdownTimer
import app.dottools.engine.Metronome
import app.dottools.engine.Stopwatch
import kotlinx.coroutines.delay
import app.dottools.data.CrashLog
import app.dottools.data.Settings
import app.dottools.data.ToolId
import app.dottools.pill.PillStashRepository
import app.dottools.pill.PillTokens
import app.dottools.sensors.Torch
import app.dottools.sensors.rememberHeading
import app.dottools.sensors.rememberLux
import app.dottools.sensors.rememberTilt
import app.dottools.tools.one
import app.dottools.tools.pad3
import app.dottools.ui.Body
import app.dottools.ui.Corner
import app.dottools.ui.DotButton
import app.dottools.ui.DotSwitch
import app.dottools.ui.DotoFamily
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Title
import app.dottools.ui.Touch
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    onTool: (ToolId) -> Unit,
    onPanel: () -> Unit,
    onStyle: () -> Unit,
    onPanelToggle: (Boolean) -> Unit,
    onPillToggle: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    val panel by Settings.panel.collectAsState()
    val pill by Settings.pill.collectAsState()
    val stashed by PillStashRepository.items.collectAsState()
    val style by Settings.style.collectAsState()
    val view = LocalView.current
    val context = LocalContext.current
    val crash by CrashLog.report.collectAsState()

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize().background(p.bg),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(2) }) {
            Column(Modifier.statusBarsPadding().padding(top = 18.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("DOT", style = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = p.fg))
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(p.accent))
                    Spacer(Modifier.width(6.dp))
                    Text("TOOLS", style = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = p.muted))
                }
                Spacer(Modifier.height(6.dp))
                Body("Instruments in your pocket, and one swipe away from any app.", color = p.muted, size = 13.sp)
            }
        }
        // Only if the app closed on its own last time: the reason, ready to copy.
        if (crash != null) {
            item(span = { GridItemSpan(2) }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(Corner)
                        .background(p.surface)
                        .border(1.dp, p.accent, Corner)
                        .padding(16.dp),
                ) {
                    Title("Dot Tools closed unexpectedly")
                    Spacer(Modifier.height(6.dp))
                    Body("Copy the report and paste it to whoever is fixing the app. It says what went wrong and nothing else.", color = p.muted, size = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DotButton("Copy report", primary = true, icon = Icons.Copy) {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("Dot Tools crash report", crash))
                            CrashLog.clear(context)
                        }
                        DotButton("Dismiss") { CrashLog.clear(context) }
                    }
                }
            }
        }
        // Dot Pill Stash & Portal card.
        item(span = { GridItemSpan(2) }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Corner)
                    .background(PillTokens.Obsidian)
                    .border(1.dp, if (pill.enabled) PillTokens.NothingRed else p.line, Corner)
                    .clickable(onClick = onPanel)
                    .padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(if (pill.enabled) PillTokens.NothingRed.copy(alpha = 0.2f) else p.raise),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (pill.enabled) PillTokens.NothingRed else p.muted),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Title("Dot Pill · Stash & Portal", color = PillTokens.WarmBone)
                        Label(
                            if (pill.enabled) {
                                if (stashed.isNotEmpty()) "● ${stashed.size} STASHED · DRAG IN OR OUT" else "ACTIVE AT PUNCH-HOLE"
                            } else {
                                "OFF"
                            },
                            color = if (stashed.isNotEmpty()) PillTokens.NothingRed else p.muted,
                        )
                    }
                    DotSwitch(pill.enabled, "Dot Pill", onPillToggle)
                }
            }
        }
        // Edge panel card.
        item(span = { GridItemSpan(2) }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Corner)
                    .background(p.surface)
                    .border(1.dp, if (panel.enabled) p.accent else p.line, Corner)
                    .clickable(onClick = onPanel)
                    .padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Panel, null, tint = if (panel.enabled) p.accent else p.fg, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Title("Edge panel")
                        Label(if (panel.enabled) "SWIPE FROM THE ${panel.side.name} EDGE" else "OFF")
                    }
                    DotSwitch(panel.enabled, "Edge panel", onPanelToggle)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("${panel.tools.size} TOOLS · ${panel.width}×${panel.height}", Modifier.weight(1f))
                    Label("CUSTOMISE", color = p.fg)
                    Icon(Icons.Next, null, tint = p.fg, modifier = Modifier.size(14.dp))
                }
            }
        }
        // Style card with quick accent swatches, inline.
        item(span = { GridItemSpan(2) }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Corner)
                    .background(p.surface)
                    .border(1.dp, p.line, Corner)
                    .clickable(onClick = onStyle)
                    .padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Style, null, tint = p.fg, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Title("Style")
                        Label("${style.numerals.name} NUMBERS · ${style.rings.name} RINGS · ${style.feel.name} TOUCH")
                    }
                    Icon(Icons.Next, null, tint = p.fg, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Accent.entries.forEach { a ->
                        val on = a == style.accent
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .border(2.dp, if (on) p.fg else Color.Transparent, CircleShape)
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(Color(a.argb))
                                .clickable {
                                    Haptics.play(view, Touch.DETENT)
                                    Settings.updateStyle { it.copy(accent = a) }
                                },
                        )
                    }
                }
            }
        }
        item(span = { GridItemSpan(2) }) {
            Label("TOOLS", Modifier.padding(top = 10.dp, bottom = 2.dp))
        }
        items(ToolId.entries.toList(), key = { it.name }) { id ->
            ToolTile(id) { onTool(id) }
        }
        item(span = { GridItemSpan(2) }) { Spacer(Modifier.navigationBarsPadding()) }
    }
}

@Composable
private fun ToolTile(id: ToolId, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1.1f)
            .clip(Corner)
            .background(p.surface)
            .border(1.dp, p.line, Corner)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.of(id), null, tint = p.fg, modifier = Modifier.size(22.dp))
            Spacer(Modifier.weight(1f))
            Label(id.title)
        }
        LiveValue(id)
    }
}

/** A glance at each tool's reading right on the tile. */
@Composable
private fun LiveValue(id: ToolId) {
    val p = LocalPalette.current
    when (id) {
        ToolId.COMPASS -> {
            val h by rememberHeading()
            Num(h?.let { "${pad3(it.degrees)}°" } ?: "—", 30.sp)
        }
        ToolId.LEVEL -> {
            val t by rememberTilt()
            Num(t?.let { "${one(it.total)}°" } ?: "—", 30.sp)
        }
        ToolId.LIGHT -> {
            val l by rememberLux()
            Row(verticalAlignment = Alignment.Bottom) {
                Num(l?.roundToInt()?.toString() ?: "—", 30.sp)
                Spacer(Modifier.width(4.dp))
                Label("LUX", Modifier.padding(bottom = 5.dp))
            }
        }
        ToolId.TORCH -> {
            val on by Torch.on.collectAsState()
            Num(if (on) "ON" else "OFF", 30.sp, color = if (on) p.accent else p.fg)
        }
        ToolId.COUNTER -> {
            val c by Settings.counter.collectAsState()
            Num("$c", 30.sp)
        }
        ToolId.GPS -> {
            val places by Settings.places.collectAsState()
            Row(verticalAlignment = Alignment.Bottom) {
                Num("${places.size}", 30.sp)
                Spacer(Modifier.width(4.dp))
                Label("SPOTS", Modifier.padding(bottom = 5.dp))
            }
        }
        ToolId.SOUND -> Label("TAP TO LISTEN", color = p.fg)
        ToolId.RULER -> Label("MM · INCH", color = p.fg)
        ToolId.TIMER -> {
            val t by CountdownTimer.state.collectAsState()
            val running = t.phase == CountdownTimer.Phase.RUNNING
            val now by produceState(System.currentTimeMillis(), running) {
                while (running) {
                    value = System.currentTimeMillis()
                    delay(250)
                }
            }
            when (t.phase) {
                CountdownTimer.Phase.IDLE -> Label("SET · ${TimeText.short(t.duration).uppercase()}", color = p.fg)
                CountdownTimer.Phase.RINGING -> Num("00:00", 30.sp, color = p.accent)
                CountdownTimer.Phase.PAUSED -> Num(TimeText.countdown(t.remaining), 30.sp, color = p.muted)
                CountdownTimer.Phase.RUNNING -> Num(TimeText.countdown(t.left(now)), 30.sp, color = p.accent)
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
            if (sw.idle) {
                Label("START", color = p.fg)
            } else {
                Num(TimeText.stopwatch(sw.elapsed(now)).first, 30.sp, color = if (running) p.accent else p.fg)
            }
        }
        ToolId.METRONOME -> {
            val bpm by Metronome.bpm.collectAsState()
            val on by Metronome.running.collectAsState()
            Row(verticalAlignment = Alignment.Bottom) {
                Num("$bpm", 30.sp, color = if (on) p.accent else p.fg)
                Spacer(Modifier.width(4.dp))
                Label("BPM", Modifier.padding(bottom = 5.dp))
            }
        }
        ToolId.TUNER -> {
            val a4 by Settings.a4.collectAsState()
            Label("A4 = $a4 HZ", color = p.fg)
        }
        ToolId.CONVERTER -> Label("LAKH · BIGHA · °F", color = p.fg)
    }
}
