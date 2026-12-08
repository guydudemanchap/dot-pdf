package app.dottools.tools

import android.os.Process
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.hardware.GlyphBridge
import app.dottools.sensors.Torch
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.DotSlider
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val RPM_MIN_HZ = 1.0f
private const val RPM_MAX_HZ = 60.0f

/**
 * Stroboscope / Tachometer (1.0–60.0 Hz / 60–3,600 RPM).
 * Drives rear flash + optional Phone (4a) Glyph Bar sync on a dedicated System.nanoTime() thread.
 */
@Composable
fun RpmTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current

    var hz by remember { mutableFloatStateOf(15.0f) }
    var duty by remember { mutableFloatStateOf(0.18f) }
    var running by remember { mutableStateOf(false) }
    var syncGlyph by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var lockPulse by remember { mutableIntStateOf(0) }

    val rpm = (hz * 60f).roundToInt()

    // Dedicated high-precision System.nanoTime() strobe loop
    val hzRef = remember { floatArrayOf(15.0f) }
    val dutyRef = remember { floatArrayOf(0.18f) }
    val glyphRef = remember { booleanArrayOf(true) }
    hzRef[0] = hz
    dutyRef[0] = duty
    glyphRef[0] = syncGlyph

    DisposableEffect(running) {
        if (!running) {
            onDispose {}
        } else {
            Torch.stopSignal()
            var alive = true
            val thread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
                try {
                    var nextCycleNs = System.nanoTime()
                    while (alive) {
                        val periodNs = (1_000_000_000.0 / hzRef[0].coerceIn(RPM_MIN_HZ, RPM_MAX_HZ)).toLong()
                        val onNs = (periodNs * dutyRef[0].coerceIn(0.05f, 0.50f)).toLong().coerceAtLeast(4_000_000L)
                        val glyph = glyphRef[0]
                        Torch.strobePulse(true, glyph)
                        sleepUntilNs(nextCycleNs + onNs) { alive }
                        if (!alive) break
                        Torch.strobePulse(false, glyph)
                        nextCycleNs += periodNs
                        val now = System.nanoTime()
                        if (nextCycleNs < now - periodNs) nextCycleNs = now
                        sleepUntilNs(nextCycleNs) { alive }
                    }
                } finally {
                    Torch.strobePulse(false, true)
                    GlyphBridge.off()
                }
            }, "dot-rpm-strobe").apply { isDaemon = true; start() }

            onDispose {
                alive = false
                runCatching { thread.join(120) }
                Torch.strobePulse(false, true)
                GlyphBridge.off()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            Torch.strobePulse(false, true)
            GlyphBridge.off()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Primary RPM / Hz telemetry
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Label("RPM")
                Num("$rpm", if (env.compact) 46.sp else 64.sp, color = if (running) p.accent else p.fg)
            }
            Column(horizontalAlignment = Alignment.End) {
                Label("HZ")
                Num(one(hz), if (env.compact) 26.sp else 34.sp, color = p.muted)
            }
        }

        // Tactile Rotary Dot-Wheel + Shockwave on Lock
        Box(
            Modifier.size(if (env.compact) 186.dp else 236.dp),
            contentAlignment = Alignment.Center,
        ) {
            RotaryDotWheel(
                hz = hz,
                running = running,
                locked = locked,
                modifier = Modifier.fillMaxSize(),
                onDeltaHz = { d ->
                    if (!locked) {
                        val next = (hz + d).coerceIn(RPM_MIN_HZ, RPM_MAX_HZ)
                        if ((next * 10f).roundToInt() != (hz * 10f).roundToInt()) {
                            Haptics.play(view, Touch.TICK)
                        }
                        hz = (next * 10f).roundToInt() / 10f
                    }
                },
            )
            DotLockShockwave(trigger = lockPulse, modifier = Modifier.fillMaxSize(), color = p.accent)
            // Center Start/Stop Strobe core button
            Box(
                Modifier
                    .size(if (env.compact) 76.dp else 92.dp)
                    .clip(CircleShape)
                    .background(if (running) p.accent else p.raise)
                    .clickable {
                        Haptics.play(view, if (running) Touch.CLICK else Touch.CONFIRM)
                        running = !running
                    },
                contentAlignment = Alignment.Center,
            ) {
                Label(if (running) "STOP" else "STROBE", color = if (running) p.onAccent else p.fg, size = 11.sp)
            }
        }

        // Harmonic octave multipliers (÷2 / ×2) + Lock dot
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton("÷2", Modifier.weight(1f), enabled = !locked, touch = Touch.DETENT) {
                hz = (hz / 2f).coerceIn(RPM_MIN_HZ, RPM_MAX_HZ)
            }
            DotButton("×2", Modifier.weight(1f), enabled = !locked, touch = Touch.DETENT) {
                hz = (hz * 2f).coerceIn(RPM_MIN_HZ, RPM_MAX_HZ)
            }
            DotButton(
                if (locked) "LOCKED" else "LOCK",
                Modifier.weight(1.2f),
                primary = locked,
                touch = Touch.CONFIRM,
            ) {
                locked = !locked
                if (locked) lockPulse++
            }
        }

        // Fine Hz + Duty cycle + Glyph Bar Sync
        Card {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("DUTY", Modifier.weight(1f))
                Label("${(duty * 100).roundToInt()}%", color = p.fg)
            }
            Spacer(Modifier.height(6.dp))
            DotSlider(
                value = (duty - 0.05f) / 0.45f,
                onChange = { f -> duty = 0.05f + f * 0.45f },
                steps = 18,
                description = "Strobe duty cycle",
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DotButton("−0.1", Modifier.weight(1f), enabled = !locked, touch = Touch.TICK) {
                    hz = ((hz - 0.1f).coerceIn(RPM_MIN_HZ, RPM_MAX_HZ) * 10f).roundToInt() / 10f
                }
                DotButton("+0.1", Modifier.weight(1f), enabled = !locked, touch = Touch.TICK) {
                    hz = ((hz + 0.1f).coerceIn(RPM_MIN_HZ, RPM_MAX_HZ) * 10f).roundToInt() / 10f
                }
                DotButton(
                    if (syncGlyph) "GLYPH ON" else "GLYPH OFF",
                    Modifier.weight(1.4f),
                    primary = syncGlyph,
                    touch = Touch.DETENT,
                ) {
                    syncGlyph = !syncGlyph
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

private fun sleepUntilNs(targetNs: Long, alive: () -> Boolean) {
    while (alive()) {
        val rem = targetNs - System.nanoTime()
        if (rem <= 0L) return
        if (rem > 2_000_000L) {
            try {
                Thread.sleep((rem - 1_000_000L) / 1_000_000L)
            } catch (_: InterruptedException) {
                return
            }
        } else {
            Thread.yield()
        }
    }
}

@Composable
private fun RotaryDotWheel(
    hz: Float,
    running: Boolean,
    locked: Boolean,
    modifier: Modifier,
    onDeltaHz: (Float) -> Unit,
) {
    val p = LocalPalette.current
    var lastAngle by remember { mutableFloatStateOf(0f) }
    val dots = 36
    val frac = ((hz - RPM_MIN_HZ) / (RPM_MAX_HZ - RPM_MIN_HZ)).coerceIn(0f, 1f)
    val litCount = (frac * dots).roundToInt()

    Canvas(
        modifier.pointerInput(locked) {
            if (locked) return@pointerInput
            detectDragGestures(
                onDragStart = { pos ->
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    lastAngle = atan2(pos.y - cy, pos.x - cx)
                },
                onDrag = { change, _ ->
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val a = atan2(change.position.y - cy, change.position.x - cx)
                    var diff = a - lastAngle
                    if (diff > PI.toFloat()) diff -= (2f * PI.toFloat())
                    if (diff < -PI.toFloat()) diff += (2f * PI.toFloat())
                    lastAngle = a
                    onDeltaHz(diff * 4.5f)
                },
            )
        },
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.43f
        for (i in 0 until dots) {
            val angle = Math.toRadians((i * (360.0 / dots)) - 90.0)
            val x = cx + cos(angle).toFloat() * r
            val y = cy + sin(angle).toFloat() * r
            val isHead = i == (litCount - 1).coerceAtLeast(0)
            val isLit = i < litCount
            val color = when {
                isHead -> p.accent
                isLit -> if (running) p.fg else p.fg.copy(alpha = 0.72f)
                else -> p.dim
            }
            val radius = when {
                isHead -> 5.2.dp.toPx()
                i % 9 == 0 -> 3.0.dp.toPx()
                else -> 2.1.dp.toPx()
            }
            drawCircle(color, radius, Offset(x, y))
        }
    }
}
