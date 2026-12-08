package app.dottools.tools

import android.Manifest
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.Instrument
import app.dottools.core.Note
import app.dottools.core.Notes
import app.dottools.data.Rings
import app.dottools.data.Settings
import app.dottools.sensors.MicTrouble
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberPitch
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.MonoFamily
import app.dottools.ui.Num
import app.dottools.ui.Segmented
import app.dottools.ui.Touch
import app.dottools.ui.numStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A chromatic and instrument tuner. The detector is YIN, accurate to well under a cent;
 * the needle settles on a spring so it reads steadily, and in tune is ±3 cents held for a moment.
 */
@Composable
fun TunerTool(env: ToolEnv) {
    val mic = rememberGranted(Manifest.permission.RECORD_AUDIO)
    if (!mic) {
        NeedsPermission("MICROPHONE", env, arrayOf(Manifest.permission.RECORD_AUDIO))
        return
    }
    val p = LocalPalette.current
    val view = LocalView.current
    val instrument by Settings.tunerInstrument.collectAsState()
    val a4 by Settings.a4.collectAsState()
    val (heardState, troubleState) = rememberPitch(active = true)
    val heard by heardState
    val trouble by troubleState
    var locked by rememberSaveable(instrument) { mutableIntStateOf(-1) }

    val f = heard.frequency
    val note: Note? = f?.let { freq ->
        when {
            instrument == Instrument.CHROMATIC -> Notes.nearest(freq, a4.toDouble())
            locked >= 0 -> {
                val m = Notes.midiOf(freq, a4.toDouble())
                Note(Notes.name(locked), Notes.octave(locked), locked, (m - locked) * 100.0, Notes.frequencyOf(locked, a4.toDouble()))
            }
            else -> Notes.nearestString(freq, a4.toDouble(), instrument.strings)
        }
    }
    val cents = note?.cents

    var inTune by remember { mutableStateOf(false) }
    var since by remember { mutableLongStateOf(0L) }
    var tightLock by remember { mutableStateOf(false) }
    var tightSince by remember { mutableLongStateOf(0L) }
    LaunchedEffect(heard) {
        val c = cents
        val now = SystemClock.uptimeMillis()
        if (c != null && abs(c) <= 3.0) {
            if (since == 0L) since = now
            if (!inTune && now - since >= 250) {
                inTune = true
                Haptics.play(view, Touch.CONFIRM)
            }
        } else if (c == null || abs(c) > 6.0) {
            since = 0L
            inTune = false
        }
        if (c != null && abs(c) <= 2.0) {
            if (tightSince == 0L) tightSince = now
            if (now - tightSince >= 250) tightLock = true
        } else {
            tightSince = 0L
            tightLock = false
        }
    }
    val tunePulse = app.dottools.ui.rememberDebouncedPulse(tightLock, rearmMs = 350L)

    val needle by animateFloatAsState(
        (cents ?: 0.0).toFloat().coerceIn(-55f, 55f),
        spring(dampingRatio = 0.82f, stiffness = 170f),
        label = "needle",
    )
    val live by animateFloatAsState(if (note != null) 1f else 0f, tween(if (note != null) 120 else 600), label = "live")

    val compact = env.compact
    val noteSize = if (compact) 64.sp else 112.sp

    @Composable
    fun Readout() {
        Box(contentAlignment = Alignment.Center) {
            DotLockShockwave(trigger = tunePulse, modifier = Modifier.size(if (compact) 110.dp else 160.dp), color = p.accent)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                NoteName(note, noteSize, inTune)
                Spacer(Modifier.height(if (compact) 2.dp else 6.dp))
                when {
                    trouble == MicTrouble.UNAVAILABLE -> Label("MIC BUSY", color = p.accent)
                    note == null -> Label("—")
                    else -> {
                        val c = cents ?: 0.0
                        val sign = if (c >= 0) "+" else "−"
                        Label(
                            "${String.format(Locale.US, "%.1f", f)} HZ · $sign${abs(c).roundToInt()} C",
                            color = if (inTune) p.accent else p.fg,
                        )
                    }
                }
            }
        }
    }

    if (compact) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Segmented(Instrument.entries.map { it to it.short }, instrument, Modifier.fillMaxWidth()) { Settings.setTunerInstrument(it) }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                TuneMeter(needle, live, inTune, Modifier.fillMaxWidth().aspectRatio(1.9f).align(Alignment.TopCenter))
                Box(Modifier.align(Alignment.BottomCenter)) { Readout() }
            }
            if (instrument != Instrument.CHROMATIC) {
                Strings(instrument, note?.midi, locked) { m -> locked = if (locked == m) -1 else m }
            }
            LevelDots(heard.level, Modifier.fillMaxWidth())
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(4.dp))
        Segmented(Instrument.entries.map { it to it.title }, instrument, Modifier.fillMaxWidth()) { Settings.setTunerInstrument(it) }
        TuneMeter(needle, live, inTune, Modifier.fillMaxWidth().aspectRatio(1.7f))
        Readout()
        if (instrument != Instrument.CHROMATIC) {
            Strings(instrument, note?.midi, locked) { m -> locked = if (locked == m) -1 else m }
            Label(if (locked >= 0) "LOCKED TO ONE STRING · TAP IT AGAIN TO FOLLOW ANY" else "FOLLOWS THE STRING YOU PLAY · TAP ONE TO LOCK IT")
        }
        LevelDots(heard.level, Modifier.fillMaxWidth())
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label("REFERENCE")
                    Label("A4 = $a4 HZ", color = p.fg)
                }
                DotButton("", icon = Icons.Minus, touch = Touch.TICK) { Settings.setA4(a4 - 1) }
                Spacer(Modifier.width(8.dp))
                DotButton("", icon = Icons.Plus, touch = Touch.TICK) { Settings.setA4(a4 + 1) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** The note in dot-matrix letters, with its sharp and octave set small beside it. */
@Composable
private fun NoteName(note: Note?, size: TextUnit, inTune: Boolean) {
    val p = LocalPalette.current
    val color by animateColorAsState(if (inTune) p.accent else if (note == null) p.dim else p.fg, tween(160), label = "note")
    Row(Modifier.semantics { contentDescription = note?.let { "${it.name}${it.octave}" } ?: "No note" }) {
        Text(
            note?.name?.take(1) ?: "—",
            style = numStyle(size, color).copy(
                lineHeight = size,
                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                    androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                    androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
                ),
            ),
        )
        Column(Modifier.padding(start = 4.dp, top = (size.value * 0.08f).dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(if (note != null && note.name.length > 1) "#" else " ", style = numStyle(size * 0.38f, color))
            Text(note?.octave?.toString() ?: " ", style = numStyle(size * 0.3f, if (note == null) p.dim else p.muted))
        }
    }
}

/**
 * An arc of dots from −50 to +50 cents. Dots light from the centre out toward the needle,
 * so how far off you are reads at a glance; the centre glows when in tune.
 */
@Composable
private fun TuneMeter(cents: Float, live: Float, inTune: Boolean, modifier: Modifier) {
    val p = LocalPalette.current
    val lines = LocalStyle.current.rings == Rings.LINES
    val full = LocalStyle.current.fullLabels
    val glow by animateFloatAsState(if (inTune) 1f else 0f, tween(220), label = "glow")
    val tm = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = 10.sp, color = p.muted)
    Canvas(modifier) {
        val sweep = 64f
        val center = Offset(size.width / 2f, size.height * 0.98f)
        val radius = minOf(size.width * 0.46f, size.height * 0.92f)
        val steps = 20
        val pos = cents.coerceIn(-50f, 50f) / 50f * sweep
        val base = 2.4.dp.toPx()
        for (i in 0..steps) {
            val c = -50f + i * 5f
            val deg = c / 50f * sweep
            val major = i % 2 == 0
            val centre = i == steps / 2
            val between = live > 0f && ((cents >= 0 && c in 0f..cents) || (cents < 0 && c in cents..0f))
            val near = live > 0f && abs(c - cents.coerceIn(-50f, 50f)) <= 2.5f
            val color = when {
                centre && glow > 0f -> p.accent
                near -> if (inTune) p.accent else p.fg
                between -> p.fg.copy(alpha = 0.35f + 0.45f * live)
                centre -> p.fg
                else -> p.dim
            }
            val r = when {
                centre -> base * (2.1f + glow * 0.6f)
                near -> base * 1.7f
                major -> base * 1.25f
                else -> base * 0.85f
            }
            mark(center, deg, radius, r, color, lines)
        }
        if (glow > 0f) {
            drawCircle(p.accent.copy(alpha = 0.18f * glow), base * 7f, polar(center, radius, 0f))
        }
        // The needle: a dotted line from the pivot, faded when nothing is heard.
        val needleColor = (if (inTune) p.accent else p.fg).copy(alpha = 0.25f + 0.75f * live)
        val inner = radius * 0.18f
        val outer = radius * 0.86f
        var d = inner
        val gap = 7.dp.toPx()
        while (d <= outer) {
            drawCircle(needleColor, 1.6.dp.toPx(), polar(center, d, pos))
            d += gap
        }
        drawCircle(p.bg, 6.dp.toPx(), center)
        drawCircle(needleColor, 6.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
        if (full) {
            val flat = tm.measure("−50", labelStyle)
            val sharp = tm.measure("+50", labelStyle)
            val l = polar(center, radius + 14.dp.toPx(), -sweep)
            val r = polar(center, radius + 14.dp.toPx(), sweep)
            drawText(flat, topLeft = Offset(l.x - flat.size.width / 2f, l.y - flat.size.height))
            drawText(sharp, topLeft = Offset(r.x - sharp.size.width / 2f, r.y - sharp.size.height))
        }
    }
}

/** The instrument's strings, low to high. The one you're playing lights; tap to lock to it. */
@Composable
private fun Strings(instrument: Instrument, playing: Int?, locked: Int, onTap: (Int) -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        instrument.strings.forEach { m ->
            val on = m == playing
            val isLocked = m == locked
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (on) p.accent else p.surface)
                    .border(if (isLocked) 2.dp else 1.dp, if (isLocked || on) p.accent else p.line, CircleShape)
                    .semantics { contentDescription = "${Notes.name(m)}${Notes.octave(m)} string" }
                    .clickable {
                        Haptics.play(view, Touch.DETENT)
                        onTap(m)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Label(Notes.name(m).replace("♯", "#"), color = if (on) p.onAccent else p.fg, size = 12.sp)
            }
        }
    }
}

/** How loud the microphone hears you: a short row of dots, so you can see it's listening. */
@Composable
private fun LevelDots(level: Float, modifier: Modifier) {
    val p = LocalPalette.current
    val shown by animateFloatAsState(level, tween(90), label = "level")
    Canvas(modifier.height(10.dp)) {
        val n = 24
        val gap = size.width / n
        val lit = (shown * n).roundToInt()
        for (i in 0 until n) {
            drawCircle(if (i < lit) p.fg.copy(alpha = 0.75f) else p.dim.copy(alpha = 0.6f), if (i < lit) 2.dp.toPx() else 1.4.dp.toPx(), Offset(gap * (i + 0.5f), size.height / 2f))
        }
    }
}
