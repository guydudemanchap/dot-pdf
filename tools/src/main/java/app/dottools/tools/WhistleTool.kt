package app.dottools.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Settings
import app.dottools.engine.SignalAudio
import app.dottools.ui.DotButton
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Segmented
import app.dottools.ui.Touch
import app.dottools.ui.haptics
import kotlin.math.cos
import kotlin.math.sin

/**
 * Acoustic safety & utility instrument tailored for Nothing Phone (4a)'s -24.0 LUFS stereo speakers:
 *  - Rescue Whistle (3150 + 3450 Hz pea-less beating profile)
 *  - Speaker Water Eject (165 Hz pulsed wave for IP64 grilles)
 *  - Reference Pitch Pipe (synced to Settings.a4)
 */
@Composable
fun WhistleTool(env: ToolEnv) {
    val p = LocalPalette.current
    val haptic = haptics()
    val active by SignalAudio.activeMode.collectAsState()
    val a4 by Settings.a4.collectAsState()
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
        SignalAudio.Mode.RESCUE -> "2.95 + 3.67 KHZ · 18 HZ FM"
        SignalAudio.Mode.SIREN -> "1.8 – 3.8 KHZ SWEEP"
        SignalAudio.Mode.EJECT -> "165 HZ PULSE"
        SignalAudio.Mode.PITCH -> "$a4 HZ · A4"
        SignalAudio.Mode.BUZZER -> ""
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = if (env.compact) 14.dp else 20.dp, vertical = 14.dp),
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
                .size(if (env.compact) 180.dp else 224.dp)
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

        DotButton(
            text = if (blowing) "Stop" else "Latch continuous",
            primary = blowing,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (blowing) SignalAudio.stop()
                else SignalAudio.startWhistle(mode, a4.toFloat())
            },
        )
    }
}
