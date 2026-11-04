package app.dottools.tools

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.BeatClock
import app.dottools.core.ClickSound
import app.dottools.data.Rings
import app.dottools.engine.Metronome
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotSwitch
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.Num
import app.dottools.ui.Segmented
import app.dottools.ui.SettingRow
import app.dottools.ui.Title
import app.dottools.ui.Touch

/**
 * Turn the ring to set the tempo (a click per beat-per-minute, a firmer one every ten),
 * tap the middle to start or stop. The ring and the beat dots flash with every click you hear.
 */
@Composable
fun MetronomeTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val context = LocalContext.current
    val running by Metronome.running.collectAsState()
    val bpm by Metronome.bpm.collectAsState()
    val beats by Metronome.beats.collectAsState()
    val sub by Metronome.subdivision.collectAsState()
    val sound by Metronome.sound.collectAsState()
    val vibrate by Metronome.vibrate.collectAsState()
    val pulse by Metronome.pulse.collectAsState()
    val audioOk by Metronome.audioOk.collectAsState()

    val flash = remember { Animatable(0f) }
    LaunchedEffect(pulse.count) {
        if (pulse.beatInBar >= 0 && running) {
            flash.snapTo(if (pulse.tick == app.dottools.core.Tick.SUB) 0.45f else 1f)
            flash.animateTo(0f, tween(220))
        } else {
            flash.snapTo(0f)
        }
    }

    // These read the engine directly, not the composed values: the dial's gesture outlives recompositions.
    fun toggle() {
        Haptics.play(view, if (Metronome.running.value) Touch.DETENT else Touch.CONFIRM)
        Metronome.toggle(context)
    }

    fun step(d: Int) {
        val now = Metronome.bpm.value
        val next = (now + d).coerceIn(20, 300)
        if (next == now) {
            Haptics.play(view, Touch.REJECT)
            return
        }
        Metronome.setBpm(next)
        Haptics.play(view, if (next % 10 == 0) Touch.DETENT else Touch.TICK)
    }

    val compact = env.compact
    val dial = @Composable { mod: Modifier ->
        TempoDial(bpm, running, flash.value, mod.rotary(Unit, 5f, onTapCenter = { toggle() }) { step(it) })
    }

    if (compact) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BeatDots(beats, if (running) pulse.beatInBar else -1, flash.value, Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                dial(Modifier.fillMaxSize().aspectRatio(1f, matchHeightConstraintsFirst = true))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PressKey(Modifier.width(52.dp), "Slower", height = 48.dp, onClick = { step(-1) }) { androidx.compose.material3.Icon(Icons.Minus, null, tint = p.fg) }
                PressKey(Modifier.weight(1f), "Tap the tempo", height = 48.dp, onClick = {
                    if (Metronome.tap(SystemClock.uptimeMillis())) Haptics.play(view, Touch.DETENT)
                }) { Label("TAP", color = p.fg) }
                PressKey(Modifier.width(52.dp), "Faster", height = 48.dp, onClick = { step(1) }) { androidx.compose.material3.Icon(Icons.Plus, null, tint = p.fg) }
            }
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        BeatDots(beats, if (running) pulse.beatInBar else -1, flash.value, Modifier.fillMaxWidth())
        dial(Modifier.fillMaxWidth(0.86f).aspectRatio(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PressKey(Modifier.width(64.dp), "Slower", onClick = { step(-1) }) { androidx.compose.material3.Icon(Icons.Minus, null, tint = p.fg) }
            PressKey(Modifier.weight(1f), "Tap the tempo", onClick = {
                if (Metronome.tap(SystemClock.uptimeMillis())) Haptics.play(view, Touch.DETENT)
            }) { Label("TAP TEMPO", color = p.fg) }
            PressKey(Modifier.width(64.dp), "Faster", onClick = { step(1) }) { androidx.compose.material3.Icon(Icons.Plus, null, tint = p.fg) }
        }
        DotButton(
            if (running) "Stop" else "Start",
            Modifier.fillMaxWidth(),
            primary = !running,
            icon = if (running) Icons.Close else Icons.Power,
            touch = if (running) Touch.DETENT else Touch.CONFIRM,
        ) { Metronome.toggle(context) }
        if (!audioOk && running) Label("NO SOUND AVAILABLE · THE BEAT STILL SHOWS", color = p.accent)

        Card {
            Title("Beats in a bar")
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Num("$beats", 34.sp, Modifier.weight(1f))
                DotButton("", icon = Icons.Minus, touch = Touch.TICK, enabled = beats > 1) { Metronome.setBeats(beats - 1) }
                Spacer(Modifier.width(8.dp))
                DotButton("", icon = Icons.Plus, touch = Touch.TICK, enabled = beats < 12) { Metronome.setBeats(beats + 1) }
            }
            Spacer(Modifier.height(14.dp))
            Title("Clicks per beat")
            Spacer(Modifier.height(10.dp))
            Segmented(listOf(1 to "1", 2 to "2", 3 to "3", 4 to "4"), sub, Modifier.fillMaxWidth()) { Metronome.setSubdivision(it) }
            Spacer(Modifier.height(14.dp))
            Title("Sound")
            Spacer(Modifier.height(10.dp))
            Segmented(ClickSound.entries.map { it to it.title }, sound, Modifier.fillMaxWidth()) { Metronome.setSound(it) }
            Spacer(Modifier.height(6.dp))
            SettingRow("Vibrate on every beat", "Feel it through the phone, even with the sound off") {
                DotSwitch(vibrate, "Vibrate on every beat") { Metronome.setVibrate(it) }
            }
        }
        Label("KEEPS PLAYING WITH THE SCREEN OFF · STOP IT HERE OR FROM THE NOTIFICATION")
        Spacer(Modifier.height(16.dp))
    }
}

/** One dot per beat in the bar. The first is larger; the one you're hearing lights up. */
@Composable
private fun BeatDots(beats: Int, current: Int, flash: Float, modifier: Modifier) {
    val p = LocalPalette.current
    Canvas(modifier.height(22.dp).semantics { contentDescription = "$beats beats in a bar" }) {
        val gap = minOf(28.dp.toPx(), size.width / (beats + 1))
        val start = size.width / 2f - gap * (beats - 1) / 2f
        val cy = size.height / 2f
        for (i in 0 until beats) {
            val on = i == current
            val base = if (i == 0) 5.dp.toPx() else 3.6.dp.toPx()
            val r = if (on) base * (1f + 0.35f * flash) else base * 0.8f
            val color = when {
                on && i == 0 -> p.accent
                on -> p.fg
                else -> p.dim
            }
            drawCircle(color, r, Offset(start + i * gap, cy))
        }
    }
}

/**
 * The tempo ring: 60 marks, lit up to the current tempo between 20 and 300 BPM.
 * The whole ring brightens for a moment on every click.
 */
@Composable
private fun TempoDial(bpm: Int, running: Boolean, flash: Float, modifier: Modifier) {
    val p = LocalPalette.current
    val lines = LocalStyle.current.rings == Rings.LINES
    val glow by animateFloatAsState(if (running) 1f else 0f, tween(300), label = "glow")
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier.semantics { contentDescription = "Tempo $bpm beats per minute. Turn to change, tap the middle to ${if (running) "stop" else "start"}." },
        contentAlignment = Alignment.Center,
    ) {
        val d = minOf(maxWidth, maxHeight).value
        val numSize = (d * 0.22f).coerceIn(28f, 80f).sp
        val small = (d * 0.035f).coerceIn(8f, 11f).sp
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = minOf(size.width, size.height) / 2f - 10.dp.toPx()
            val marks = 60
            val span = 300f
            val startDeg = -150f
            val frac = (bpm - 20) / 280f
            val lit = (frac * (marks - 1)).toInt()
            for (i in 0 until marks) {
                val deg = startDeg + span * i / (marks - 1)
                val on = i <= lit
                val head = i == lit
                val big = i % 5 == 0
                val base = (if (big) 2.4f else 1.6f).dp.toPx()
                val color = when {
                    head -> p.accent
                    on -> p.fg.copy(alpha = 0.55f + 0.45f * flash * glow)
                    else -> p.dim
                }
                mark(c, deg, r, if (head) base * 1.8f else base, color, lines)
            }
            // A soft halo that pulses with the beat.
            if (glow > 0f && flash > 0f) {
                drawCircle(p.accent.copy(alpha = 0.10f * flash * glow), r * 0.62f, c)
            }
            drawCircle(p.line, r * 0.62f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Num("$bpm", numSize)
            Label(BeatClock.tempoName(bpm), color = if (running) p.accent else p.muted, size = small * 1.15f)
            Spacer(Modifier.height(4.dp))
            Label(if (running) "TAP TO STOP" else "TAP TO START", color = p.muted, size = small)
        }
    }
}
