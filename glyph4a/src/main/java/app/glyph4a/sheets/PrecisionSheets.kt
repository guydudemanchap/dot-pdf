package app.glyph4a.sheets

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphPatterns
import app.glyph4a.core.GuitarString
import app.glyph4a.core.PitchCore
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphHaptics
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.hardware.HapticCue
import app.glyph4a.ui.ChoiceChipsRow
import app.glyph4a.ui.EventTuningCard
import app.glyph4a.ui.GeistSans
import app.glyph4a.ui.GlyphIcons
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.HardwareTwinHero
import app.glyph4a.ui.MonoTelemetryStyle
import app.glyph4a.ui.SectionLabel
import app.glyph4a.ui.SheetHeader
import app.glyph4a.ui.SoundPickerRow
import app.glyph4a.ui.SwissButton
import app.glyph4a.ui.SwissCard
import app.glyph4a.ui.SwissSliderRow
import app.glyph4a.ui.SwissSwitchRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.atan2
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ------------------------------------------------------------------ 7. Level & Tuner

private enum class PrecisionTab(val label: String) {
    LEVEL("Face-Down Level"),
    TUNER("Backplate Tuner"),
}

@Composable
fun LevelTunerSheet(
    levels: IntArray,
    hwLevels: IntArray,
    onRequestMicPermission: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(PrecisionTab.LEVEL) }

    var levelActive by remember { mutableStateOf(false) }
    var tiltDeg by remember { mutableFloatStateOf(0f) }
    var levelLocked by remember { mutableStateOf(true) }

    var tunerActive by remember { mutableStateOf(false) }
    var targetString by remember { mutableStateOf<GuitarString?>(null) }
    var detectedNote by remember { mutableStateOf("—") }
    var detectedCents by remember { mutableFloatStateOf(0f) }
    var detectedHz by remember { mutableFloatStateOf(0f) }
    var refTonePlaying by remember { mutableStateOf(false) }
    var refString by remember { mutableStateOf(GuitarString.A2) }

    DisposableEffect(levelActive, tab) {
        if (!levelActive || tab != PrecisionTab.LEVEL) {
            return@DisposableEffect onDispose {}
        }
        val sm = context.getSystemService(SensorManager::class.java)
        val acc = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        var filtered = 0f
        var wasLocked = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val rawDeg = Math.toDegrees(atan2(y.toDouble(), sqrt((x * x + z * z).toDouble()))).toFloat()
                filtered = filtered * 0.78f + rawDeg * 0.22f
                tiltDeg = filtered
                val res = GlyphMath.bipolar(filtered, maxAbs = 20f, deadband = 0.5f)
                levelLocked = res.locked
                if (res.locked && !wasLocked) {
                    GlyphHaptics.play(HapticCue.LOCK)
                }
                wasLocked = res.locked
                val lbl = if (res.locked) "Level · LOCKED" else "Level · ${String.format(Locale.US, "%+.1f°", filtered)}"
                GlyphEngine.pushLiveFrame(GlyphOwner.LEVEL_TUNER, res.levels, lbl)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (acc != null) {
            sm.registerListener(listener, acc, SensorManager.SENSOR_DELAY_GAME)
        }
        onDispose {
            sm?.unregisterListener(listener)
            GlyphEngine.releaseIfOwner(GlyphOwner.LEVEL_TUNER)
        }
    }

    @SuppressLint("MissingPermission")
    fun startTuner() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onRequestMicPermission()
            return
        }
        tunerActive = true
        GlyphEngine.runExclusive(GlyphOwner.LEVEL_TUNER, "Tuner · Listening") {
            val sr = 44_100
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
                    .apply { startRecording() }
            }.getOrNull() ?: return@runExclusive

            val buf = ShortArray(2048)
            var wasLocked = false
            try {
                while (coroutineContext.isActive && tunerActive) {
                    val read = rec.read(buf, 0, buf.size)
                    if (read >= 1024) {
                        val reading = PitchCore.detect(buf, sr)
                        if (reading != null) {
                            val tStr = targetString
                            val cents = if (tStr != null) PitchCore.centsAgainst(reading.hz, tStr.hz) else reading.cents
                            detectedHz = reading.hz
                            detectedCents = cents
                            detectedNote = tStr?.label ?: "${reading.note}${reading.octave}"
                            val res = GlyphMath.bipolar(cents, maxAbs = 50f, deadband = 2f)
                            if (res.locked && !wasLocked) GlyphHaptics.play(HapticCue.LOCK)
                            wasLocked = res.locked
                            val lbl = if (res.locked) "$detectedNote · IN TUNE" else "$detectedNote · ${String.format(Locale.US, "%+.0f¢", cents)}"
                            GlyphEngine.pushLiveFrame(GlyphOwner.LEVEL_TUNER, res.levels, lbl)
                        }
                    }
                    delay(40L)
                }
            } finally {
                tunerActive = false
                runCatching { rec.stop(); rec.release() }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            levelActive = false
            tunerActive = false
            refTonePlaying = false
            GlyphAudio.stopReferenceTone()
            GlyphEngine.releaseIfOwner(GlyphOwner.LEVEL_TUNER)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Level & Tuner",
            subtitle = "Bipolar signed meter (-15..+15) locking center bars A3+A4 at L5 within ±0.5° or ±2¢ with X-axis lock haptic.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = if (tab == PrecisionTab.LEVEL) {
                if (levelLocked) "Locked ±0.5° · A3+A4 L5" else String.format(Locale.US, "Tilt %+.1f°", tiltDeg)
            } else {
                "$detectedNote · ${String.format(Locale.US, "%+.0f¢", detectedCents)}"
            },
        )

        ChoiceChipsRow(
            items = PrecisionTab.entries,
            selected = tab,
            labelOf = { it.label },
            onSelect = { next ->
                tab = next
                levelActive = false
                tunerActive = false
                refTonePlaying = false
                GlyphAudio.stopReferenceTone()
                GlyphEngine.releaseIfOwner(GlyphOwner.LEVEL_TUNER)
            },
        )

        if (tab == PrecisionTab.LEVEL) {
            SwissCard {
                Text(
                    text = String.format(Locale.US, "%+.1f°", tiltDeg),
                    color = if (levelLocked) GlyphTokens.Ink else GlyphTokens.Muted,
                    style = MonoTelemetryStyle.copy(fontSize = 32.sp, fontWeight = FontWeight.Medium),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (levelLocked) "Dead-flat lock (A3 + A4 at L5)" else "Tilt toward center to lock A3 + A4",
                    color = GlyphTokens.Muted,
                    fontFamily = GeistSans,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(14.dp))
                SwissButton(
                    text = if (levelActive) "Stop Accelerometer" else "Start Live Level",
                    icon = if (levelActive) GlyphIcons.Stop else GlyphIcons.Play,
                    activeRed = levelActive,
                    primaryWhite = !levelActive,
                    onClick = {
                        levelActive = !levelActive
                        if (!levelActive) GlyphEngine.releaseIfOwner(GlyphOwner.LEVEL_TUNER)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                SwissSliderRow(
                    label = "Manual Tilt Test",
                    valueText = String.format(Locale.US, "%+.1f°", tiltDeg),
                    value = tiltDeg,
                    valueRange = -20f..20f,
                    onValueChange = { deg ->
                        levelActive = false
                        val wasLocked = levelLocked
                        tiltDeg = deg
                        val res = GlyphMath.bipolar(deg, maxAbs = 20f, deadband = 0.5f)
                        levelLocked = res.locked
                        if (res.locked && !wasLocked) GlyphHaptics.play(HapticCue.LOCK)
                        GlyphEngine.pushLiveFrame(GlyphOwner.LEVEL_TUNER, res.levels, "Level · ${String.format(Locale.US, "%+.1f°", deg)}")
                    },
                )
            }
        } else {
            SwissCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = detectedNote,
                        color = GlyphTokens.Ink,
                        style = MonoTelemetryStyle.copy(fontSize = 30.sp, fontWeight = FontWeight.Medium),
                    )
                    Text(
                        text = if (detectedHz > 0f) String.format(Locale.US, "%.1f Hz · %+.0f¢", detectedHz, detectedCents) else "Chromatic / Guitar",
                        color = GlyphTokens.Muted,
                        style = MonoTelemetryStyle.copy(fontSize = 13.sp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                ChoiceChipsRow(
                    items = listOf<GuitarString?>(null) + GuitarString.entries,
                    selected = targetString,
                    labelOf = { it?.label ?: "Chromatic" },
                    onSelect = { targetString = it },
                )
                Spacer(Modifier.height(14.dp))
                SwissButton(
                    text = if (tunerActive) "Stop Tuner" else "Start Mic Tuner",
                    icon = if (tunerActive) GlyphIcons.Stop else GlyphIcons.Play,
                    activeRed = tunerActive,
                    primaryWhite = !tunerActive,
                    onClick = {
                        if (tunerActive) {
                            tunerActive = false
                            GlyphEngine.releaseIfOwner(GlyphOwner.LEVEL_TUNER)
                        } else {
                            startTuner()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            SectionLabel("Reference Tone Generator")
            SwissCard {
                ChoiceChipsRow(
                    items = GuitarString.entries,
                    selected = refString,
                    labelOf = { "${it.label} · ${it.hz.roundToInt()}Hz" },
                    onSelect = { s ->
                        refString = s
                        if (refTonePlaying) GlyphAudio.startReferenceTone(s.hz)
                    },
                )
                Spacer(Modifier.height(12.dp))
                SwissButton(
                    text = if (refTonePlaying) "Stop ${refString.label} Tone" else "Play ${refString.label} (${String.format(Locale.US, "%.1f Hz", refString.hz)})",
                    icon = if (refTonePlaying) GlyphIcons.Stop else GlyphIcons.SoundOn,
                    activeRed = refTonePlaying,
                    onClick = {
                        refTonePlaying = !refTonePlaying
                        if (refTonePlaying) {
                            GlyphAudio.startReferenceTone(refString.hz)
                        } else {
                            GlyphAudio.stopReferenceTone()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 8. Focus & Breath

private enum class BreathMode(val label: String, val inhale: Float, val holdIn: Float, val exhale: Float, val holdOut: Float) {
    BOX_4444("Box 4-4-4-4", 4f, 4f, 4f, 4f),
    CALM_478("Calm 4-7-8", 4f, 7f, 8f, 0f),
}

@Composable
fun FocusBreathSheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
    onBack: () -> Unit,
) {
    var breathMode by remember { mutableStateOf(BreathMode.BOX_4444) }
    var breathRunning by remember { mutableStateOf(false) }
    var breathCue by remember { mutableStateOf("Silent visual pacer") }

    var pomoMinutes by remember { mutableIntStateOf(25) }
    var pomoRunning by remember { mutableStateOf(false) }
    var pomoRemainingSec by remember { mutableIntStateOf(25 * 60) }

    fun stopAllFocus() {
        breathRunning = false
        pomoRunning = false
        GlyphEngine.releaseIfOwner(GlyphOwner.FOCUS)
    }

    fun startBreath(mode: BreathMode) {
        pomoRunning = false
        breathRunning = true
        val capPct = config.tuningFor(EventSlot.FOCUS_COMPLETE).brightnessCapPct
        GlyphEngine.runExclusive(GlyphOwner.FOCUS, "Breath · ${mode.label}") {
            val total = mode.inhale + mode.holdIn + mode.exhale + mode.holdOut
            val start = SystemClock.elapsedRealtime()
            while (coroutineContext.isActive && breathRunning) {
                val t = ((SystemClock.elapsedRealtime() - start) / 1000f) % total
                val frame: IntArray
                when {
                    t < mode.inhale -> {
                        val p = (t / mode.inhale) * 100f
                        breathCue = "Inhale · ${String.format(Locale.US, "%.1fs", mode.inhale - t)}"
                        frame = GlyphMath.linear30(p, topDown = false)
                    }
                    t < mode.inhale + mode.holdIn -> {
                        breathCue = "Hold · ${String.format(Locale.US, "%.1fs", mode.inhale + mode.holdIn - t)}"
                        frame = GlyphMath.full(3)
                    }
                    t < mode.inhale + mode.holdIn + mode.exhale -> {
                        val u = (t - mode.inhale - mode.holdIn) / mode.exhale
                        breathCue = "Exhale · ${String.format(Locale.US, "%.1fs", mode.inhale + mode.holdIn + mode.exhale - t)}"
                        frame = GlyphMath.linear30((1f - u) * 100f, topDown = false)
                    }
                    else -> {
                        breathCue = "Rest · ${String.format(Locale.US, "%.1fs", total - t)}"
                        frame = GlyphMath.zero()
                    }
                }
                GlyphEngine.pushLiveFrame(GlyphOwner.FOCUS, frame, "Breath · $breathCue", eventCapPct = capPct)
                delay(55L)
            }
        }
    }

    fun startPomodoro() {
        breathRunning = false
        pomoRunning = true
        val totalSec = pomoMinutes * 60
        if (pomoRemainingSec <= 0 || pomoRemainingSec > totalSec) pomoRemainingSec = totalSec
        val capPct = config.tuningFor(EventSlot.FOCUS_COMPLETE).brightnessCapPct
        GlyphEngine.runExclusive(GlyphOwner.FOCUS, "Pomodoro · ${pomoMinutes}m") {
            while (coroutineContext.isActive && pomoRunning && pomoRemainingSec > 0) {
                val pct = (pomoRemainingSec.toFloat() / totalSec) * 100f
                val mm = pomoRemainingSec / 60
                val ss = pomoRemainingSec % 60
                val clock = String.format(Locale.US, "%02d:%02d", mm, ss)
                GlyphEngine.pushLiveFrame(GlyphOwner.FOCUS, GlyphMath.linear30Clamped(pct), "Focus · $clock", eventCapPct = capPct)
                delay(1000L)
                pomoRemainingSec = (pomoRemainingSec - 1).coerceAtLeast(0)
            }
            if (pomoRemainingSec == 0 && pomoRunning) {
                pomoRunning = false
                GlyphEngine.playEventSequence(
                    owner = GlyphOwner.FOCUS,
                    label = "Focus Complete",
                    steps = GlyphPatterns.completionBloomSequence(),
                    slot = EventSlot.FOCUS_COMPLETE,
                    force = true,
                )
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopAllFocus() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Focus & Breath",
            subtitle = "Zero-audio peripheral breath pacer and 30-step Pomodoro desk drain with customizable completion bloom.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = if (breathRunning) breathCue else if (pomoRunning) String.format(Locale.US, "Focus %02d:%02d", pomoRemainingSec / 60, pomoRemainingSec % 60) else "Idle · Silent",
        )

        SectionLabel("Silent Breath Pacer")
        SwissCard {
            ChoiceChipsRow(
                items = BreathMode.entries,
                selected = breathMode,
                labelOf = { it.label },
                onSelect = { m ->
                    breathMode = m
                    if (breathRunning) startBreath(m)
                },
            )
            Spacer(Modifier.height(10.dp))
            Text(text = breathCue, color = GlyphTokens.Muted, style = MonoTelemetryStyle.copy(fontSize = 13.sp))
            Spacer(Modifier.height(14.dp))
            SwissButton(
                text = if (breathRunning) "Stop Breath Pacer" else "Start ${breathMode.label}",
                icon = if (breathRunning) GlyphIcons.Stop else GlyphIcons.Play,
                activeRed = breathRunning,
                primaryWhite = !breathRunning,
                onClick = { if (breathRunning) stopAllFocus() else startBreath(breathMode) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionLabel("Pomodoro 30-Step Drain")
        SwissCard {
            ChoiceChipsRow(
                items = listOf(15, 25, 45),
                selected = pomoMinutes,
                labelOf = { "${it} min" },
                onSelect = { m ->
                    pomoMinutes = m
                    if (!pomoRunning) pomoRemainingSec = m * 60
                },
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = String.format(Locale.US, "%02d:%02d", pomoRemainingSec / 60, pomoRemainingSec % 60),
                color = GlyphTokens.Ink,
                style = MonoTelemetryStyle.copy(fontSize = 30.sp, fontWeight = FontWeight.Medium),
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SwissButton(
                    text = if (pomoRunning) "Pause" else "Start Focus",
                    icon = if (pomoRunning) GlyphIcons.Stop else GlyphIcons.Play,
                    activeRed = pomoRunning,
                    primaryWhite = !pomoRunning,
                    onClick = {
                        if (pomoRunning) {
                            pomoRunning = false
                            GlyphEngine.releaseIfOwner(GlyphOwner.FOCUS)
                        } else {
                            startPomodoro()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                SwissButton(
                    text = "Reset",
                    onClick = {
                        pomoRunning = false
                        pomoRemainingSec = pomoMinutes * 60
                        GlyphEngine.releaseIfOwner(GlyphOwner.FOCUS)
                    },
                    modifier = Modifier.weight(0.7f),
                )
            }
        }

        SectionLabel("Focus Complete Sound & Tuning")
        EventTuningCard(
            slot = EventSlot.FOCUS_COMPLETE,
            config = config,
            liveTestLabel = "Test Focus Complete",
            onLiveTest = {
                GlyphEngine.playEventSequence(
                    owner = GlyphOwner.FOCUS,
                    label = "Focus Complete",
                    steps = GlyphPatterns.completionBloomSequence(),
                    slot = EventSlot.FOCUS_COMPLETE,
                    force = true,
                )
            },
        )

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 9. Metronome & Decibel Guard

@Composable
fun MetronomeDbSheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
    onRequestMicPermission: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var metroRunning by remember { mutableStateOf(false) }
    var currentBeat by remember { mutableIntStateOf(1) }

    var dbRunning by remember { mutableStateOf(false) }
    var liveDb by remember { mutableFloatStateOf(42f) }

    fun stopAll() {
        metroRunning = false
        dbRunning = false
        GlyphEngine.releaseIfOwner(GlyphOwner.METRONOME_DB)
    }

    fun startMetronome() {
        dbRunning = false
        metroRunning = true
        GlyphEngine.runExclusive(GlyphOwner.METRONOME_DB, "Metronome · ${config.metronomeBpm} BPM") {
            var beatIdx = 0
            while (coroutineContext.isActive && metroRunning) {
                val cfg = GlyphPrefs.config.value
                val tuning = cfg.tuningFor(EventSlot.METRONOME)
                val periodMs = (60_000.0 / cfg.metronomeBpm.coerceIn(40, 200)).toLong()
                val isDownbeat = beatIdx % cfg.metronomeBeats == 0
                currentBeat = (beatIdx % cfg.metronomeBeats) + 1

                val flash = if (isDownbeat) intArrayOf(5, 2, 0, 0, 0, 0) else intArrayOf(0, 0, 0, 0, 1, 4)
                val decay = if (isDownbeat) intArrayOf(2, 0, 0, 0, 0, 0) else intArrayOf(0, 0, 0, 0, 0, 1)
                GlyphEngine.pushLiveFrame(
                    GlyphOwner.METRONOME_DB,
                    flash,
                    "Beat $currentBeat/${cfg.metronomeBeats} · ${cfg.metronomeBpm} BPM",
                    eventCapPct = tuning.brightnessCapPct,
                )
                GlyphHaptics.play(if (isDownbeat) HapticCue.CLICK else HapticCue.TICK, tuning.hapticPunch)
                if (cfg.metronomeClick) {
                    GlyphAudio.playMetronomeClick(accent = isDownbeat, slot = cfg.soundFor(EventSlot.METRONOME))
                }

                val flashMs = (periodMs * 0.22).toLong().coerceIn(45L, 120L)
                val decayMs = (periodMs * 0.14).toLong().coerceIn(30L, 80L)
                delay(flashMs)
                if (!metroRunning) break
                GlyphEngine.pushLiveFrame(GlyphOwner.METRONOME_DB, decay, "Beat $currentBeat/${cfg.metronomeBeats} · ${cfg.metronomeBpm} BPM", eventCapPct = tuning.brightnessCapPct)
                delay(decayMs)
                if (!metroRunning) break
                GlyphEngine.pushLiveFrame(GlyphOwner.METRONOME_DB, GlyphMath.zero(), "Metronome · ${cfg.metronomeBpm} BPM")
                val rest = (periodMs - flashMs - decayMs).coerceAtLeast(20L)
                delay(rest)
                beatIdx++
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startDbGuard() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onRequestMicPermission()
            return
        }
        metroRunning = false
        dbRunning = true
        GlyphEngine.runExclusive(GlyphOwner.METRONOME_DB, "Decibel Guard") {
            val sr = 44_100
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(2048)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
                    .apply { startRecording() }
            }.getOrNull() ?: return@runExclusive
            val buf = ShortArray(1024)
            try {
                while (coroutineContext.isActive && dbRunning) {
                    val read = rec.read(buf, 0, buf.size)
                    if (read > 0) {
                        var sum = 0.0
                        for (i in 0 until read) {
                            val v = buf[i] / 32768.0
                            sum += v * v
                        }
                        val rms = sqrt(sum / read).coerceAtLeast(1e-6)
                        val spl = (20.0 * log10(rms) + 94.0).toFloat().coerceIn(25f, 110f)
                        liveDb = liveDb * 0.65f + spl * 0.35f
                        val thresh = GlyphPrefs.config.value.dbGuardThreshold.toFloat()
                        val frame = if (liveDb < thresh) {
                            GlyphMath.zero()
                        } else {
                            val overPct = ((liveDb - thresh) / 25f * 100f).coerceIn(4f, 100f)
                            GlyphMath.linear30(overPct, topDown = false)
                        }
                        val lbl = if (liveDb < thresh) "dB Guard · ${liveDb.roundToInt()} dB (Quiet)" else "dB Guard · ${liveDb.roundToInt()} dB"
                        GlyphEngine.pushLiveFrame(GlyphOwner.METRONOME_DB, frame, lbl)
                    }
                    delay(50L)
                }
            } finally {
                dbRunning = false
                runCatching { rec.stop(); rec.release() }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopAll() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Metronome & Decibel Guard",
            subtitle = "Downbeat A1 (L5) vs off-beat A6 (L4) visual metronome, plus a room noise guard that stays dark below threshold.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = when {
                metroRunning -> "Beat $currentBeat/${config.metronomeBeats} · ${config.metronomeBpm} BPM"
                dbRunning -> "${liveDb.roundToInt()} dB · Guard ≥ ${config.dbGuardThreshold} dB"
                else -> "${config.metronomeBpm} BPM · Guard ${config.dbGuardThreshold} dB"
            },
        )

        SectionLabel("Visual Metronome")
        SwissCard {
            SwissSliderRow(
                label = "Tempo",
                valueText = "${config.metronomeBpm} BPM",
                value = config.metronomeBpm.toFloat(),
                valueRange = 40f..200f,
                onValueChange = { v -> GlyphPrefs.update { it.copy(metronomeBpm = v.roundToInt()) } },
            )
            Spacer(Modifier.height(10.dp))
            ChoiceChipsRow(
                items = listOf(3, 4, 6),
                selected = config.metronomeBeats,
                labelOf = { "$it/4" },
                onSelect = { b -> GlyphPrefs.update { it.copy(metronomeBeats = b) } },
            )
            Spacer(Modifier.height(12.dp))
            SwissSwitchRow(
                title = "Audible click",
                subtitle = "Disable for completely silent visual tempo.",
                checked = config.metronomeClick,
                onCheckedChange = { c -> GlyphPrefs.update { it.copy(metronomeClick = c) } },
            )
            Spacer(Modifier.height(10.dp))
            SoundPickerRow(slot = EventSlot.METRONOME, sound = config.soundFor(EventSlot.METRONOME))
            Spacer(Modifier.height(14.dp))
            SwissButton(
                text = if (metroRunning) "Stop Metronome" else "Start Metronome",
                icon = if (metroRunning) GlyphIcons.Stop else GlyphIcons.Play,
                activeRed = metroRunning,
                primaryWhite = !metroRunning,
                onClick = { if (metroRunning) stopAll() else startMetronome() },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionLabel("Decibel Guard")
        SwissCard {
            SwissSliderRow(
                label = "Trigger threshold",
                valueText = "${config.dbGuardThreshold} dB",
                value = config.dbGuardThreshold.toFloat(),
                valueRange = 45f..95f,
                onValueChange = { v -> GlyphPrefs.update { it.copy(dbGuardThreshold = v.roundToInt()) } },
            )
            Spacer(Modifier.height(10.dp))
            SwissButton(
                text = if (dbRunning) "Stop Decibel Guard (${liveDb.roundToInt()} dB)" else "Start Decibel Guard",
                icon = if (dbRunning) GlyphIcons.Stop else GlyphIcons.Play,
                activeRed = dbRunning,
                primaryWhite = !dbRunning,
                onClick = { if (dbRunning) stopAll() else startDbGuard() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            SwissSliderRow(
                label = "Test Room Level",
                valueText = "${liveDb.roundToInt()} dB",
                value = liveDb,
                valueRange = 30f..100f,
                onValueChange = { db ->
                    dbRunning = false
                    metroRunning = false
                    liveDb = db
                    val t = config.dbGuardThreshold.toFloat()
                    val frame = if (db < t) GlyphMath.zero() else GlyphMath.linear30(((db - t) / 25f * 100f).coerceIn(4f, 100f))
                    GlyphEngine.pushLiveFrame(GlyphOwner.METRONOME_DB, frame, "dB Test · ${db.roundToInt()} dB")
                },
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}
