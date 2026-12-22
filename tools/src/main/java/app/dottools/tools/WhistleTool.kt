package app.dottools.tools

import android.Manifest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Settings
import app.dottools.engine.SignalAudio
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberSound
import app.dottools.ui.Card
import app.dottools.ui.DotBar
import app.dottools.ui.DotButton
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Segmented
import app.dottools.ui.Touch
import app.dottools.ui.haptics
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Maximum-SPL acoustic safety instrument tailored for Nothing Phone (4a) dual stereo speakers:
 *  - Rescue Whistle: 3-tone resonance chord (2780 + 3140 + 3620 Hz), tanh(3.5x), 36 Hz trill
 *  - Siren Sweep: 2400–4000 Hz rescue sweep
 *  - Water Eject: 165 Hz pulsed wave for IP64 grilles
 *  - Reference Pitch Pipe: pure sine synced to Settings.a4
 */
@Composable
fun WhistleTool(env: ToolEnv) {
    val p = LocalPalette.current
    val haptic = haptics()
    val active by SignalAudio.activeMode.collectAsState()
    val alarmMax by SignalAudio.alarmMaxActive.collectAsState()
    val dspBoost by SignalAudio.dspBoostActive.collectAsState()
    val a4 by Settings.a4.collectAsState()
    val soundOffset by Settings.soundOffset.collectAsState()
    val micGranted = rememberGranted(Manifest.permission.RECORD_AUDIO)
    val liveMic = if (micGranted) rememberSound(active = true, resetKey = 0).value else null
    var mode by remember { mutableStateOf(SignalAudio.Mode.RESCUE) }
    val blowing = active == mode

    DisposableEffect(Unit) {
        onDispose {
            if (SignalAudio.activeMode.value != SignalAudio.Mode.BUZZER) {
                SignalAudio.stop()
            }
        }
    }

    val freqLabel = when (mode) {
        SignalAudio.Mode.RESCUE -> "2.78 · 3.14 · 3.62 KHZ"
        SignalAudio.Mode.SIREN -> "2.4 – 4.0 KHZ SWEEP"
        SignalAudio.Mode.EJECT -> "165 HZ PULSE"
        SignalAudio.Mode.PITCH -> "$a4 HZ · A4"
        SignalAudio.Mode.BUZZER -> ""
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = if (env.compact) 14.dp else 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Segmented(
            options = listOf(
                SignalAudio.Mode.RESCUE to "Rescue",
                SignalAudio.Mode.SIREN to "Siren",
                SignalAudio.Mode.EJECT to "Eject",
                SignalAudio.Mode.PITCH to "A4",
            ),
            selected = mode,
            modifier = Modifier.fillMaxWidth(),
            onSelect = { next ->
                mode = next
                if (active != null) SignalAudio.startWhistle(next, a4.toFloat())
            },
        )

        Box(
            Modifier
                .size(if (env.compact) 168.dp else 216.dp)
                .pointerInput(mode, a4) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        haptic(Touch.PRESS)
                        SignalAudio.startWhistle(mode, a4.toFloat())
                        waitForUpOrCancellation()
                        SignalAudio.stop()
                        haptic(Touch.DETENT)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val c = center
                val r = size.minDimension * 0.44f
                val dots = 36
                for (i in 0 until dots) {
                    val ang = (i.toFloat() / dots) * (Math.PI * 2.0)
                    val pt = Offset(c.x + (cos(ang) * r).toFloat(), c.y + (sin(ang) * r).toFloat())
                    drawCircle(
                        color = if (blowing) p.accent else p.dim,
                        radius = if (blowing && i % 3 == 0) 4.dp.toPx() else 2.2.dp.toPx(),
                        center = pt,
                    )
                }
                drawCircle(
                    color = if (blowing) p.accent.copy(alpha = 0.16f) else p.surface,
                    radius = r * 0.78f,
                    center = c,
                )
                drawCircle(
                    color = if (blowing) p.accent else p.line,
                    radius = r * 0.78f,
                    center = c,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Num(
                    text = if (blowing) "ON" else "HOLD",
                    size = if (env.compact) 28.sp else 36.sp,
                    color = if (blowing) p.accent else p.fg,
                )
                Label(freqLabel, color = if (blowing) p.accent else p.muted)
            }
        }

        // Minimal dot-matrix Output Ceiling card (MAX alarm gain + DSP boost + live mic dB bar if already granted)
        Card {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Label("OUTPUT CEILING")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDotLabel("MAX", alarmMax)
                    StatusDotLabel("DSP", dspBoost)
                }
            }
            if (micGranted && liveMic != null) {
                val db = (liveMic.db + soundOffset).coerceIn(20f, 120f)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    DotBar(
                        fraction = ((db - 25f) / 90f).coerceIn(0f, 1f),
                        modifier = Modifier.weight(1f),
                        dots = 14,
                        highThreshold = 0.72f,
                    )
                    Spacer(Modifier.width(8.dp))
                    Label("${db.roundToInt()} DB", color = if (db >= 85f) p.accent else p.fg)
                }
            }
        }

        DotButton(
            text = if (blowing) "Stop" else "Latch",
            primary = blowing,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (blowing) SignalAudio.stop()
                else SignalAudio.startWhistle(mode, a4.toFloat())
            },
        )
    }
}

@Composable
private fun StatusDotLabel(tag: String, active: Boolean) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (active) p.accent else p.dim))
        Label(tag, color = if (active) p.fg else p.muted, size = 10.sp)
    }
}
