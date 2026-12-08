package app.dottools.tools

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.engine.SignalAudio
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.SlidingDotSegmented
import app.dottools.ui.Touch
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class ToneWave(val label: String) {
    SINE("Sine"),
    TRI("Tri"),
    PULSE("Pulse"),
}

private enum class StereoRoute(val label: String, val targetPos: Float) {
    LEFT("L", 0f),
    BOTH("BOTH", 0.5f),
    RIGHT("R", 1f),
}

private const val TONE_MIN_HZ = 20.0
private const val TONE_MAX_HZ = 20_000.0

private fun fracToHz(frac: Float): Float =
    (TONE_MIN_HZ * (TONE_MAX_HZ / TONE_MIN_HZ).pow(frac.coerceIn(0f, 1f).toDouble())).toFloat()

private fun hzToFrac(hz: Float): Float =
    (ln((hz.toDouble() / TONE_MIN_HZ).coerceAtLeast(1.0)) / ln(TONE_MAX_HZ / TONE_MIN_HZ)).toFloat().coerceIn(0f, 1f)

/**
 * Signal Generator (20 Hz – 20,000 Hz, Sine/Triangle/Pulse, L/BOTH/R Stereo Tester)
 * + 165 Hz IP64 Water/Dust Eject cycle synced with X-axis haptic sweeps.
 */
@Composable
fun ToneTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current

    var dialFrac by remember { mutableFloatStateOf(hzToFrac(440f)) }
    var wave by remember { mutableStateOf(ToneWave.SINE) }
    var route by remember { mutableStateOf(StereoRoute.BOTH) }
    var playing by remember { mutableStateOf(false) }
    var ejectRemainingMs by remember { mutableIntStateOf(0) }
    var ejectPulse by remember { mutableIntStateOf(0) }

    val ejecting = ejectRemainingMs > 0
    val hz = if (ejecting) 165f else fracToHz(dialFrac)

    // Live audio refs read by synthesis thread without recreating AudioTrack
    val hzRef = remember { floatArrayOf(440f) }
    val waveRef = remember { intArrayOf(0) }
    val routeRef = remember { intArrayOf(1) }
    val ejectRef = remember { booleanArrayOf(false) }
    hzRef[0] = hz
    waveRef[0] = wave.ordinal
    routeRef[0] = route.ordinal
    ejectRef[0] = ejecting

    // 12-second 165 Hz Water/Dust Eject cycle synced with X-axis haptic sweeps
    LaunchedEffect(ejecting) {
        if (!ejecting) return@LaunchedEffect
        var left = ejectRemainingMs
        var step = 0
        while (left > 0) {
            if (step % 2 == 0) Haptics.play(view, Touch.PRESS) else Haptics.play(view, Touch.DETENT)
            delay(350L)
            left = (left - 350).coerceAtLeast(0)
            ejectRemainingMs = left
            step++
        }
        ejectPulse++
        Haptics.play(view, Touch.CONFIRM)
    }

    val activeAudio = playing || ejecting
    DisposableEffect(activeAudio) {
        if (!activeAudio) {
            onDispose {}
        } else {
            SignalAudio.stop()
            var alive = true
            val thread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                val sr = 44_100
                val minBuf = AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                val track = runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build(),
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sr)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                .build(),
                        )
                        .setBufferSizeInBytes(minBuf)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                }.getOrNull() ?: return@Thread

                val frames = 512
                val buf = ShortArray(frames * 2)
                var phase = 0.0
                var frame = 0L
                val ramp = 320
                try {
                    track.play()
                    while (alive) {
                        val f = hzRef[0].toDouble().coerceIn(TONE_MIN_HZ, TONE_MAX_HZ)
                        val wIdx = waveRef[0]
                        val rIdx = routeRef[0]
                        val isEject = ejectRef[0]
                        val gain = if (isEject) 0.94 else 0.72
                        for (i in 0 until frames) {
                            val envGain = if (frame < ramp) frame.toDouble() / ramp else 1.0
                            phase += f / sr
                            phase -= floor(phase)
                            val sample = if (isEject) {
                                // Pulsed 165 Hz sine sweep (550 ms on / 150 ms off)
                                val mod = (frame % (sr * 7 / 10)).toInt()
                                val gate = if (mod < sr * 55 / 100) 1.0 else 0.0
                                sin(2.0 * PI * phase) * gate
                            } else {
                                when (wIdx) {
                                    0 -> sin(2.0 * PI * phase)
                                    1 -> 4.0 * abs(phase - 0.5) - 1.0 // triangle
                                    else -> if (phase < 0.35) 1.0 else -1.0 // pulse
                                }
                            }
                            val v = (sample * gain * envGain * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                            val lOut = if (isEject || rIdx == 0 || rIdx == 1) v else 0
                            val rOut = if (isEject || rIdx == 2 || rIdx == 1) v else 0
                            buf[i * 2] = lOut
                            buf[i * 2 + 1] = rOut
                            frame++
                        }
                        track.write(buf, 0, buf.size)
                    }
                } finally {
                    runCatching { track.stop(); track.release() }
                }
            }, "dot-tone-gen").apply { isDaemon = true; start() }

            onDispose {
                alive = false
                runCatching { thread.join(140) }
            }
        }
    }

    val dotPos by animateFloatAsState(
        targetValue = route.targetPos,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "stereoDot",
    )

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Frequency readout + Stereo balance indicator
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Label(if (ejecting) "WATER EJECT" else wave.label.uppercase(), color = if (activeAudio) p.accent else p.muted)
                Row(verticalAlignment = Alignment.Bottom) {
                    val hzText = if (hz >= 1000f) String.format(java.util.Locale.US, "%.2f", hz / 1000f) else "${hz.roundToInt()}"
                    Num(hzText, if (env.compact) 42.sp else 58.sp, color = if (activeAudio) p.accent else p.fg)
                    Label(if (hz >= 1000f) " KHZ" else " HZ", Modifier.padding(bottom = 8.dp), color = p.muted)
                }
            }
            if (ejecting) {
                Num("${(ejectRemainingMs / 1000) + 1}S", 26.sp, color = p.accent)
            } else {
                Label(route.label, color = p.fg)
            }
        }

        // Logarithmic Rotary Dot Dial (20 Hz – 20 kHz)
        Box(Modifier.size(if (env.compact) 178.dp else 224.dp), contentAlignment = Alignment.Center) {
            ToneRotaryDial(
                frac = if (ejecting) (ejectRemainingMs / 12_000f) else dialFrac,
                active = activeAudio,
                modifier = Modifier.fillMaxSize(),
                onDelta = { d ->
                    if (!ejecting) {
                        val next = (dialFrac + d).coerceIn(0f, 1f)
                        if ((next * 48f).roundToInt() != (dialFrac * 48f).roundToInt()) {
                            Haptics.play(view, Touch.TICK)
                        }
                        dialFrac = next
                    }
                },
            )
            DotLockShockwave(trigger = ejectPulse, modifier = Modifier.fillMaxSize(), color = p.accent)
            Box(
                Modifier
                    .size(if (env.compact) 74.dp else 88.dp)
                    .clip(CircleShape)
                    .background(if (playing && !ejecting) p.accent else p.raise)
                    .clickable {
                        Haptics.play(view, Touch.CONFIRM)
                        if (ejecting) ejectRemainingMs = 0
                        playing = !playing
                    },
                contentAlignment = Alignment.Center,
            ) {
                Label(if (playing && !ejecting) "STOP" else "PLAY", color = if (playing && !ejecting) p.onAccent else p.fg, size = 11.sp)
            }
        }

        // Quick frequency presets
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(60f to "60", 440f to "440", 1000f to "1K", 4000f to "4K", 12000f to "12K").forEach { (f, tag) ->
                val near = !ejecting && abs(hz - f) / f < 0.04f
                Box(
                    Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(if (near) p.accent else p.surface)
                        .clickable {
                            Haptics.play(view, Touch.DETENT)
                            ejectRemainingMs = 0
                            dialFrac = hzToFrac(f)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Label(tag, color = if (near) p.onAccent else p.muted, size = 10.sp)
                }
            }
        }

        // Waveform selector
        SlidingDotSegmented(
            options = ToneWave.entries.map { it to it.label },
            selected = wave,
            modifier = Modifier.fillMaxWidth(),
        ) { wave = it }

        // Stereo L / BOTH / R tester with bouncing Nothing Red dot
        Card {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Label("L")
                Canvas(Modifier.weight(1f).height(20.dp).padding(horizontal = 12.dp)) {
                    val cy = size.height / 2f
                    val dots = 11
                    for (i in 0 until dots) {
                        val x = size.width * i / (dots - 1f)
                        drawCircle(p.dim, 2.dp.toPx(), Offset(x, cy))
                    }
                    val bx = size.width * dotPos
                    drawCircle(p.accent, 5.2.dp.toPx(), Offset(bx, cy))
                }
                Label("R")
            }
            Spacer(Modifier.height(10.dp))
            SlidingDotSegmented(
                options = StereoRoute.entries.map { it to it.label },
                selected = route,
                modifier = Modifier.fillMaxWidth(),
            ) { route = it }
        }

        // Dedicated 165 Hz IP64 Water / Dust Eject trigger
        DotButton(
            text = if (ejecting) "STOP EJECT" else "165 HZ WATER EJECT",
            modifier = Modifier.fillMaxWidth(),
            primary = ejecting,
            touch = Touch.CONFIRM,
        ) {
            if (ejecting) {
                ejectRemainingMs = 0
            } else {
                playing = false
                ejectRemainingMs = 12_000
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ToneRotaryDial(frac: Float, active: Boolean, modifier: Modifier, onDelta: (Float) -> Unit) {
    val p = LocalPalette.current
    var lastAngle by remember { mutableFloatStateOf(0f) }
    val curOnDelta by rememberUpdatedState(onDelta)
    val dots = 36
    val lit = (frac.coerceIn(0f, 1f) * dots).roundToInt()

    Canvas(
        modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { pos ->
                    lastAngle = atan2(pos.y - size.height / 2f, pos.x - size.width / 2f)
                },
                onDrag = { change, _ ->
                    val a = atan2(change.position.y - size.height / 2f, change.position.x - size.width / 2f)
                    var d = a - lastAngle
                    if (d > PI.toFloat()) d -= (2f * PI.toFloat())
                    if (d < -PI.toFloat()) d += (2f * PI.toFloat())
                    lastAngle = a
                    curOnDelta(d / (2f * PI.toFloat()))
                },
            )
        },
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.43f
        for (i in 0 until dots) {
            val ang = Math.toRadians(i * (360.0 / dots) - 90.0)
            val pt = Offset(cx + cos(ang).toFloat() * r, cy + sin(ang).toFloat() * r)
            val isHead = i == (lit - 1).coerceAtLeast(0)
            val isLit = i < lit
            val col = when {
                isHead -> p.accent
                isLit -> if (active) p.fg else p.fg.copy(alpha = 0.72f)
                else -> p.dim
            }
            val rad = if (isHead) 5.dp.toPx() else if (i % 9 == 0) 3.dp.toPx() else 2.dp.toPx()
            drawCircle(col, rad, pt)
        }
    }
}
