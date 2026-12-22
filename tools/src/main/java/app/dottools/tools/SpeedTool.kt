package app.dottools.tools

import android.Manifest
import android.annotation.SuppressLint
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.foundation.border
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberHeading
import app.dottools.sensors.rememberLocation
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.SlidingDotSegmented
import app.dottools.ui.Touch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private enum class SpeedMode(val label: String) {
    GPS("GPS"),
    RADAR("RADAR"),
}

internal enum class SpeedUnit(val label: String, val fromMps: Float, val arcMax: Float) {
    KMH("KM/H", 3.6f, 160f),
    MPH("MPH", 2.2369363f, 100f),
    MPS("M/S", 1.0f, 45f),
    KN("KN", 1.9438445f, 85f),
    ;

    fun next(): SpeedUnit = entries[(ordinal + 1) % entries.size]
}

/**
 * Pure-Kotlin GPS drift filtering, unit conversion, and zoomed 18.5 kHz acoustic Doppler FFT
 * math for [SpeedTool].
 */
internal object SpeedMath {
    const val CARRIER_HZ = 18_500.0
    const val SPEED_OF_SOUND_MPS = 343.0
    const val DOPPLER_SPAN_HZ = 400.0
    const val DOPPLER_BINS = 65 // 12.5 Hz spacing across 18,100..18,900 Hz
    const val DRIFT_FLOOR_KMH = 1.2f

    /** Convert raw speed (m/s) with GNSS accuracy filter; suppresses stationary drift < 1.2 km/h. */
    fun filterGpsMps(rawSpeedMps: Float, hasSpeed: Boolean, accuracyM: Float): Float {
        if (!hasSpeed || accuracyM > 35f || rawSpeedMps < 0f) return 0f
        val kmh = rawSpeedMps * 3.6f
        return if (kmh < DRIFT_FLOOR_KMH) 0f else rawSpeedMps
    }

    fun convert(mps: Float, unit: SpeedUnit): Float = (mps.coerceAtLeast(0f)) * unit.fromMps

    /** Acoustic Doppler formula: v = Δf * c / (2 * f0), positive = approaching, negative = receding. */
    fun dopplerVelocityMps(deltaHz: Double, carrierHz: Double = CARRIER_HZ): Double =
        (deltaHz * SPEED_OF_SOUND_MPS) / (2.0 * carrierHz)

    /**
     * Zoomed Hann-windowed Goertzel spectral estimator around [carrierHz] ± [DOPPLER_SPAN_HZ].
     * Ignores direct speaker-to-mic carrier leakage within ±24 Hz of [carrierHz], returning
     * signed radial velocity in m/s (or 0.0 when no reflected Doppler peak exceeds the noise floor).
     */
    fun estimateDopplerMps(
        pcm: ShortArray,
        sampleRate: Int = 44_100,
        carrierHz: Double = CARRIER_HZ,
        minSnr: Double = 4.2,
    ): Double {
        val n = pcm.size
        if (n < 512) return 0.0
        val windowed = DoubleArray(n)
        val invN = 1.0 / (n - 1)
        for (i in 0 until n) {
            val hann = 0.5 * (1.0 - cos(2.0 * PI * i * invN))
            windowed[i] = (pcm[i] / 32768.0) * hann
        }

        val startHz = carrierHz - DOPPLER_SPAN_HZ
        val stepHz = (2.0 * DOPPLER_SPAN_HZ) / (DOPPLER_BINS - 1)
        val mags = DoubleArray(DOPPLER_BINS)
        val centerIdx = DOPPLER_BINS / 2

        var sumMag = 0.0
        var countMag = 0
        for (b in 0 until DOPPLER_BINS) {
            val freq = startHz + b * stepHz
            val mag = goertzelMagnitude(windowed, sampleRate, freq)
            mags[b] = mag
            if (abs(b - centerIdx) >= 3) {
                sumMag += mag
                countMag++
            }
        }
        val noiseFloor = if (countMag > 0) (sumMag / countMag).coerceAtLeast(1e-6) else 1e-6

        var bestIdx = -1
        var bestMag = 0.0
        // Skip ±2 bins (±25 Hz) around direct carrier leakage
        for (b in 1 until DOPPLER_BINS - 1) {
            if (abs(b - centerIdx) <= 2) continue
            if (mags[b] > bestMag) {
                bestMag = mags[b]
                bestIdx = b
            }
        }
        if (bestIdx < 0 || bestMag / noiseFloor < minSnr) return 0.0

        // Parabolic peak interpolation for sub-bin Hz accuracy
        val y0 = mags[bestIdx - 1]
        val y1 = mags[bestIdx]
        val y2 = mags[bestIdx + 1]
        val denom = (y0 - 2.0 * y1 + y2)
        val shift = if (abs(denom) > 1e-9) (0.5 * (y0 - y2) / denom).coerceIn(-0.5, 0.5) else 0.0
        val peakHz = startHz + (bestIdx + shift) * stepHz
        val deltaHz = peakHz - carrierHz
        return dopplerVelocityMps(deltaHz, carrierHz).coerceIn(-4.5, 4.5)
    }

    private fun goertzelMagnitude(samples: DoubleArray, sampleRate: Int, targetHz: Double): Double {
        val omega = 2.0 * PI * targetHz / sampleRate
        val coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for (x in samples) {
            val s = x + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        val power = sPrev * sPrev + sPrev2 * sPrev2 - coeff * sPrev * sPrev2
        return sqrt(max(0.0, power))
    }
}

/**
 * Dual-mode Speedometer (`SpeedTool`):
 *  1. `GPS` — Multi-band GNSS speedometer with 24-dot sweeping arc, Nothing Red peak marker,
 *     unit cycling (KM/H · MPH · M/S · KN), trip distance, heading, and auto 0–60 / 0–100 sprint timer.
 *  2. `RADAR` — Close-range 18.5 kHz acoustic Doppler velocity needle (+m/s white approaching,
 *     −m/s Nothing Red receding) with peak-velocity hold.
 */
@Composable
fun SpeedTool(env: ToolEnv) {
    val p = LocalPalette.current
    var mode by rememberSaveable { mutableStateOf(SpeedMode.GPS) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = if (env.compact) 12.dp else 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (mode) {
                SpeedMode.GPS -> GpsSpeedPane(env)
                SpeedMode.RADAR -> RadarDopplerPane(env)
            }
        }
        Spacer(Modifier.height(10.dp))
        SlidingDotSegmented(
            options = SpeedMode.entries.map { it to it.label },
            selected = mode,
            modifier = Modifier.fillMaxWidth(),
        ) { mode = it }
    }
}

@Composable
private fun GpsSpeedPane(env: ToolEnv) {
    val fine = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    if (!fine) {
        NeedsPermission(
            "LOCATION",
            env,
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
        return
    }
    val p = LocalPalette.current
    val view = LocalView.current
    val loc by rememberLocation(active = true)
    val heading by rememberHeading()

    var unit by rememberSaveable { mutableStateOf(SpeedUnit.KMH) }
    var peakMps by remember { mutableFloatStateOf(0f) }
    var tripMeters by remember { mutableDoubleStateOf(0.0) }
    var lastLoc by remember { mutableStateOf<Location?>(null) }

    // Automatic 0–60 / 0–100 km/h sprint timer
    var sprintArmed by remember { mutableStateOf(true) }
    var sprintStartMs by remember { mutableLongStateOf(0L) }
    var sprint60Sec by remember { mutableStateOf<Float?>(null) }
    var sprint100Sec by remember { mutableStateOf<Float?>(null) }

    val speedMps = loc?.let { SpeedMath.filterGpsMps(it.speed, it.hasSpeed(), it.accuracy) } ?: 0f
    val kmh = speedMps * 3.6f

    LaunchedEffect(loc) {
        val cur = loc ?: return@LaunchedEffect
        val filtered = SpeedMath.filterGpsMps(cur.speed, cur.hasSpeed(), cur.accuracy)
        if (filtered > peakMps) peakMps = filtered

        val prev = lastLoc
        if (prev != null && cur.accuracy <= 28f && filtered > 0f) {
            val step = prev.distanceTo(cur)
            if (step in 1.5f..500f) tripMeters += step
        }
        lastLoc = cur

        val curKmh = filtered * 3.6f
        val now = SystemClock.elapsedRealtime()
        if (curKmh < SpeedMath.DRIFT_FLOOR_KMH) {
            sprintArmed = true
            sprintStartMs = 0L
        } else if (sprintArmed && sprintStartMs == 0L && curKmh >= 2.0f) {
            sprintStartMs = now
            sprint60Sec = null
            sprint100Sec = null
        }
        if (sprintStartMs > 0L) {
            val elapsed = (now - sprintStartMs) / 1000f
            if (sprint60Sec == null && curKmh >= 60f) {
                sprint60Sec = elapsed
                Haptics.play(view, Touch.CONFIRM)
            }
            if (sprint100Sec == null && curKmh >= 100f) {
                sprint100Sec = elapsed
                sprintArmed = false
                Haptics.play(view, Touch.CONFIRM)
            }
        }
    }

    val shownSpeed = SpeedMath.convert(speedMps, unit)
    val peakShown = SpeedMath.convert(peakMps, unit)
    val speedFrac = (shownSpeed / unit.arcMax).coerceIn(0f, 1f)
    val peakFrac = (peakShown / unit.arcMax).coerceIn(0f, 1f)
    val animFrac by animateFloatAsState(
        targetValue = speedFrac,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "gpsArc",
    )

    val bearing = loc?.takeIf { it.hasBearing() && speedMps > 0.5f }?.bearing ?: heading?.degrees ?: 0f
    val speedText = if (unit == SpeedUnit.MPS) String.format(Locale.US, "%.1f", shownSpeed) else "${shownSpeed.roundToInt()}"
    val peakText = if (unit == SpeedUnit.MPS) String.format(Locale.US, "%.1f", peakShown) else "${peakShown.roundToInt()}"

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (env.compact) 8.dp else 12.dp),
    ) {
        // Hero 24-dot sweeping speedometer arc + tappable unit readout
        Box(
            Modifier
                .fillMaxWidth(if (env.compact) 0.94f else 0.88f)
                .aspectRatio(1.18f),
            contentAlignment = Alignment.Center,
        ) {
            SpeedDotArc(
                fraction = animFrac,
                peakFraction = peakFrac,
                modifier = Modifier.fillMaxSize(),
            )
            Column(
                Modifier
                    .clip(CircleShape)
                    .clickable {
                        Haptics.play(view, Touch.DETENT)
                        unit = unit.next()
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Num(
                    text = speedText,
                    size = if (env.compact) 46.sp else 68.sp,
                    color = if (kmh >= 100f) p.accent else p.fg,
                )
                Label(unit.label, color = p.accent, size = 11.sp)
            }
        }

        // Compact telemetry row: Peak · Distance · Heading
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SpeedStat("PEAK", peakText, unit.label, Modifier.weight(1f), accentValue = peakMps > 0f)
            SpeedStat("DIST", distanceText(tripMeters.toFloat()), "", Modifier.weight(1f))
            if (!env.compact) {
                SpeedStat("HDG", "${pad3(bearing)}°", cardinal(bearing), Modifier.weight(1f))
            }
        }

        // Auto 0–60 / 0–100 km/h sprint timer + one-tap Reset dot
        if (!env.compact) {
            Card {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Label("0–60 KM/H")
                        Num(sprint60Sec?.let { "${one(it)}S" } ?: "—", 22.sp, color = if (sprint60Sec != null) p.accent else p.fg)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Label("0–100 KM/H")
                        Num(sprint100Sec?.let { "${one(it)}S" } ?: "—", 22.sp, color = if (sprint100Sec != null) p.accent else p.fg)
                    }
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(p.raise)
                            .clickable {
                                Haptics.play(view, Touch.DETENT)
                                peakMps = 0f
                                tripMeters = 0.0
                                sprint60Sec = null
                                sprint100Sec = null
                                sprintStartMs = 0L
                                sprintArmed = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Label("RST", color = p.accent, size = 9.sp)
                    }
                }
            }
        } else {
            DotButton("RESET", Modifier.fillMaxWidth(), touch = Touch.DETENT) {
                peakMps = 0f
                tripMeters = 0.0
                sprint60Sec = null
                sprint100Sec = null
                sprintStartMs = 0L
                sprintArmed = true
            }
        }
    }
}

@Composable
private fun SpeedDotArc(
    fraction: Float,
    peakFraction: Float,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    Canvas(modifier) {
        val dots = 24
        val startDeg = -210.0
        val sweepDeg = 240.0
        val r = minOf(size.width, size.height) * 0.44f
        val c = Offset(size.width / 2f, size.height * 0.56f)
        val lit = (fraction.coerceIn(0f, 1f) * dots).roundToInt().coerceIn(0, dots)
        val peakIdx = if (peakFraction > 0.01f) ((peakFraction.coerceIn(0f, 1f) * (dots - 1)).roundToInt()) else -1

        for (i in 0 until dots) {
            val ang = Math.toRadians(startDeg + (i / (dots - 1f)) * sweepDeg)
            val pt = Offset(c.x + (cos(ang) * r).toFloat(), c.y + (sin(ang) * r).toFloat())
            val isPeak = i == peakIdx
            val isOn = i < lit
            val isHead = lit > 0 && i == lit - 1
            val col = when {
                isPeak -> p.accent
                isHead -> p.fg
                isOn -> p.fg.copy(alpha = 0.85f)
                else -> p.dim
            }
            val dotR = when {
                isPeak -> 5.0.dp.toPx()
                isHead -> 4.2.dp.toPx()
                isOn -> 3.0.dp.toPx()
                else -> 2.1.dp.toPx()
            }
            if (isPeak) {
                drawCircle(p.accent.copy(alpha = 0.24f), dotR * 1.9f, pt)
            }
            drawCircle(col, dotR, pt)
        }
    }
}

@Composable
private fun SpeedStat(
    title: String,
    value: String,
    unit: String,
    modifier: Modifier,
    accentValue: Boolean = false,
) {
    val p = LocalPalette.current
    Card(modifier) {
        Label(title, size = 9.sp)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Num(value, 22.sp, color = if (accentValue) p.accent else p.fg)
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Label(unit, Modifier.padding(bottom = 3.dp), size = 9.sp)
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun RadarDopplerPane(env: ToolEnv) {
    val micGranted = rememberGranted(Manifest.permission.RECORD_AUDIO)
    if (!micGranted) {
        NeedsPermission("MICROPHONE", env, arrayOf(Manifest.permission.RECORD_AUDIO))
        return
    }
    val p = LocalPalette.current
    val view = LocalView.current

    var running by remember { mutableStateOf(false) }
    var velocityMps by remember { mutableFloatStateOf(0f) }
    var peakApproach by remember { mutableFloatStateOf(0f) }
    var peakRecede by remember { mutableFloatStateOf(0f) }
    var micTrouble by remember { mutableStateOf(false) }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                running = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(running) {
        if (!running) {
            velocityMps = 0f
            onDispose {}
        } else {
            micTrouble = false
            var alive = true
            val sr = 44_100
            val fftN = 2048
            val activeTrack = java.util.concurrent.atomic.AtomicReference<AudioTrack?>(null)
            val activeRec = java.util.concurrent.atomic.AtomicReference<AudioRecord?>(null)

            // Continuous 18.5 kHz ultrasonic carrier emitter
            val txThread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                val minTx = AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(2048)
                val track = runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build(),
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sr)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build(),
                        )
                        .setBufferSizeInBytes(minTx)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                }.getOrNull() ?: return@Thread
                activeTrack.set(track)

                val frames = 512
                val buf = ShortArray(frames)
                var phase = 0.0
                var totalFrames = 0L
                val ramp = 440
                try {
                    track.play()
                    while (alive) {
                        for (i in 0 until frames) {
                            val envGain = if (totalFrames < ramp) totalFrames.toDouble() / ramp else 1.0
                            phase += SpeedMath.CARRIER_HZ / sr
                            phase -= floor(phase)
                            buf[i] = (sin(2.0 * PI * phase) * 0.72 * envGain * Short.MAX_VALUE)
                                .toInt().coerceIn(-32767, 32767).toShort()
                            totalFrames++
                        }
                        track.write(buf, 0, buf.size)
                    }
                } finally {
                    activeTrack.set(null)
                    runCatching { track.stop(); track.release() }
                }
            }, "dot-doppler-tx").apply { isDaemon = true; start() }

            // Simultaneous zoomed 18.5 kHz ± 400 Hz receiver
            val rxThread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val minRx = AudioRecord.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(fftN * 2)
                val first = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.UNPROCESSED,
                        sr,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minRx * 2,
                    )
                }.getOrNull()
                val rec = if (first != null && first.state == AudioRecord.STATE_INITIALIZED) {
                    first
                } else {
                    runCatching { first?.release() }
                    val fallback = runCatching {
                        AudioRecord(
                            MediaRecorder.AudioSource.MIC,
                            sr,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            minRx * 2,
                        )
                    }.getOrNull()
                    if (fallback != null && fallback.state == AudioRecord.STATE_INITIALIZED) {
                        fallback
                    } else {
                        runCatching { fallback?.release() }
                        null
                    }
                }
                if (rec == null) {
                    micTrouble = true
                    return@Thread
                }
                activeRec.set(rec)
                val pcm = ShortArray(fftN)
                var smoothed = 0.0
                try {
                    rec.startRecording()
                    while (alive) {
                        var read = 0
                        while (alive && read < fftN) {
                            val r = rec.read(pcm, read, fftN - read)
                            if (r <= 0) break
                            read += r
                        }
                        if (!alive || read < fftN) break
                        val est = SpeedMath.estimateDopplerMps(pcm, sr)
                        smoothed = if (est == 0.0) smoothed * 0.55 else smoothed * 0.45 + est * 0.55
                        val v = if (abs(smoothed) < 0.08) 0f else smoothed.toFloat()
                        velocityMps = v
                        if (v > peakApproach) peakApproach = v
                        if (v < peakRecede) peakRecede = v
                    }
                } finally {
                    activeRec.set(null)
                    runCatching { rec.stop(); rec.release() }
                }
            }, "dot-doppler-rx").apply { isDaemon = true; start() }

            onDispose {
                alive = false
                runCatching { activeTrack.get()?.stop() }
                runCatching { activeRec.get()?.stop() }
                runCatching { txThread.join(140) }
                runCatching { rxThread.join(140) }
                velocityMps = 0f
            }
        }
    }

    val animVel by animateFloatAsState(
        targetValue = (velocityMps / 3.5f).coerceIn(-1f, 1f),
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
        label = "dopplerNeedle",
    )
    val receding = velocityMps < -0.08f
    val approaching = velocityMps > 0.08f
    val signText = when {
        approaching -> "+${one(velocityMps)}"
        receding -> "−${one(abs(velocityMps))}"
        else -> "0.0"
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (env.compact) 10.dp else 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Label(
                    when {
                        micTrouble -> "MIC BUSY"
                        !running -> "18.5 KHZ STANDBY"
                        approaching -> "APPROACHING"
                        receding -> "RECEDING"
                        else -> "18.5 KHZ LOCKED"
                    },
                    color = if (receding || micTrouble) p.accent else if (approaching) p.fg else p.muted,
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Num(
                        signText,
                        if (env.compact) 42.sp else 58.sp,
                        color = if (receding) p.accent else p.fg,
                    )
                    Label(" M/S", Modifier.padding(bottom = 8.dp), color = p.muted)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Label("PK +", color = p.fg, size = 9.sp)
                Num("+${one(peakApproach)}", 18.sp, color = p.fg)
                Label("PK −${one(abs(peakRecede))}", color = p.accent, size = 9.sp)
            }
        }

        // Centered Nothing dot-matrix velocity needle (+m/s right white, −m/s left Nothing Red)
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(if (env.compact) 1.55f else 1.48f)
                .clip(app.dottools.ui.cardShape())
                .background(Color.Black)
                .border(1.dp, if (running) p.line else p.line.copy(alpha = 0.5f), app.dottools.ui.cardShape()),
        ) {
            DopplerNeedleCanvas(
                norm = animVel,
                running = running,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton(
                text = if (running) "STOP RADAR" else "START RADAR",
                modifier = Modifier.weight(1.3f),
                primary = running,
                touch = Touch.CONFIRM,
            ) {
                running = !running
            }
            DotButton(
                text = "ZERO",
                modifier = Modifier.weight(0.7f),
                touch = Touch.DETENT,
            ) {
                peakApproach = 0f
                peakRecede = 0f
                velocityMps = 0f
            }
        }
    }
}

@Composable
private fun DopplerNeedleCanvas(
    norm: Float,
    running: Boolean,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    Canvas(modifier.padding(14.dp)) {
        val c = Offset(size.width / 2f, size.height * 0.84f)
        val r = minOf(size.width * 0.44f, size.height * 0.74f)
        val dots = 21 // center index 10 = 0 m/s
        val mid = dots / 2
        val activeSteps = (abs(norm) * mid).roundToInt().coerceIn(0, mid)
        val crispWhite = Color(0xFFF0F0F2)
        val nothingRed = Color(0xFFD71921)

        // Semicircular dot scale (-90° = straight up 0.0, right = +m/s white, left = -m/s red)
        for (i in 0 until dots) {
            val offsetFromCenter = i - mid // -10..+10
            val deg = -90.0 + (offsetFromCenter.toDouble() / mid) * 76.0
            val rad = Math.toRadians(deg)
            val pt = Offset(c.x + (cos(rad) * r).toFloat(), c.y + (sin(rad) * r).toFloat())
            val isZero = i == mid
            val litRight = norm > 0.02f && offsetFromCenter in 1..activeSteps
            val litLeft = norm < -0.02f && -offsetFromCenter in 1..activeSteps
            val col = when {
                isZero -> if (running) crispWhite else p.dim
                litRight -> crispWhite
                litLeft -> nothingRed
                else -> p.dim.copy(alpha = 0.55f)
            }
            val dotR = when {
                isZero -> 3.6.dp.toPx()
                litRight || litLeft -> 3.2.dp.toPx()
                else -> 2.0.dp.toPx()
            }
            drawCircle(col, dotR, pt)
        }

        // Dotted living needle pointing along deflection angle
        val needleDeg = -90.0 + norm.coerceIn(-1f, 1f) * 76.0
        val needleRad = Math.toRadians(needleDeg)
        val needleColor = when {
            norm < -0.04f -> nothingRed
            norm > 0.04f -> crispWhite
            running -> crispWhite.copy(alpha = 0.75f)
            else -> p.dim
        }
        val needleDots = 9
        for (k in 1..needleDots) {
            val f = k / needleDots.toFloat()
            val pt = Offset(c.x + (cos(needleRad) * r * 0.88f * f).toFloat(), c.y + (sin(needleRad) * r * 0.88f * f).toFloat())
            val isTip = k == needleDots
            drawCircle(needleColor, if (isTip) 4.4.dp.toPx() else 2.0.dp.toPx(), pt)
        }
        drawCircle(if (norm < -0.04f) nothingRed else crispWhite, 4.2.dp.toPx(), c)
    }
}
