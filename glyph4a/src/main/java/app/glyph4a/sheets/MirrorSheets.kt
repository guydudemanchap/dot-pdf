package app.glyph4a.sheets

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphPatterns
import app.glyph4a.core.GlyphStep
import app.glyph4a.core.ShakePeekStyle
import app.glyph4a.core.SoundMapping
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphHaptics
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.hardware.HapticCue
import app.glyph4a.service.GlyphMonitorService
import app.glyph4a.service.GlyphProgressListenerService
import app.glyph4a.ui.ChoiceChipsRow
import app.glyph4a.ui.EventTuningCard
import app.glyph4a.ui.GeistSans
import app.glyph4a.ui.GlyphIcons
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.HardwareTwinHero
import app.glyph4a.ui.PatternRadioList
import app.glyph4a.ui.SectionLabel
import app.glyph4a.ui.SheetHeader
import app.glyph4a.ui.SwissButton
import app.glyph4a.ui.SwissCard
import app.glyph4a.ui.SwissSliderRow
import app.glyph4a.ui.SwissSwitchRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ------------------------------------------------------------------ 4. Volume & Live Progress

@Composable
fun VolumeProgressSheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val listenerConnected by GlyphProgressListenerService.connected.collectAsState()
    val liveProgress by GlyphProgressListenerService.progress.collectAsState()

    var testVol by remember { mutableIntStateOf(8) }
    var demoProgress by remember { mutableIntStateOf(60) }

    DisposableEffect(Unit) {
        onDispose {
            GlyphEngine.releaseIfOwner(GlyphOwner.VOLUME)
            GlyphEngine.releaseIfOwner(GlyphOwner.PROGRESS)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Volume & Live Progress",
            subtitle = "30-step hardware volume mirror (2 levels per click, zero end-chime) and numeric progress bar mirroring.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = liveProgress?.let { "${it.title} · ${it.pct}%" } ?: "Vol $testVol/15 · 2 levels/click",
        )

        SectionLabel("Volume Mirror (0–15)")
        SwissCard {
            SwissSwitchRow(
                title = "Volume Mirror",
                subtitle = "Observes real Android media volume. Never plays an end-chime at 0% or 100%.",
                checked = config.volumeMirrorEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(volumeMirrorEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(10.dp))
            SwissSwitchRow(
                title = "14 ms Mechanical Tick",
                subtitle = "Optional subtle dry click on each volume step (strictly zero end-chime).",
                checked = config.volumeMechanicalTick,
                onCheckedChange = { tick -> GlyphPrefs.update { it.copy(volumeMechanicalTick = tick) } },
            )
            Spacer(Modifier.height(14.dp))
            SwissSliderRow(
                label = "Interactive Volume Test",
                valueText = "$testVol / 15 (${testVol * 2}/30 steps)",
                value = testVol.toFloat(),
                valueRange = 0f..15f,
                steps = 14,
                onValueChange = { raw ->
                    val step = raw.roundToInt().coerceIn(0, 15)
                    if (step != testVol) {
                        testVol = step
                        GlyphEngine.pushLiveFrame(GlyphOwner.VOLUME, GlyphMath.volumeSteps(step, 15), "Volume · $step/15")
                        GlyphHaptics.play(HapticCue.TICK)
                        if (config.volumeMechanicalTick) GlyphAudio.playMechanicalTick()
                    }
                },
            )
        }

        SectionLabel("Live Progress Mirror")
        SwissCard {
            SwissSwitchRow(
                title = "Numeric progress notifications",
                subtitle = "Mirrors active delivery, download, and timer progress bars via 30-step linear math.",
                checked = config.progressMirrorEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(progressMirrorEnabled = enabled) }
                    if (!enabled) GlyphEngine.releaseIfOwner(GlyphOwner.PROGRESS)
                },
            )
            Spacer(Modifier.height(12.dp))
            SwissButton(
                text = if (listenerConnected) "Notification Access Connected" else "Grant Notification Access",
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            SwissSliderRow(
                label = "Progress Bar Demo",
                valueText = "$demoProgress%",
                value = demoProgress.toFloat(),
                valueRange = 0f..100f,
                onValueChange = { raw ->
                    val p = raw.roundToInt().coerceIn(0, 100)
                    demoProgress = p
                    GlyphEngine.pushLiveFrame(GlyphOwner.PROGRESS, GlyphMath.linear30Clamped(p.toFloat()), "Progress · $p%")
                },
            )
        }

        SectionLabel("Progress Complete Chime & Tuning")
        EventTuningCard(
            slot = EventSlot.PROGRESS_COMPLETE,
            config = config,
            liveTestLabel = "Test 100% Progress Complete",
            onLiveTest = {
                GlyphEngine.playEventSequence(
                    owner = GlyphOwner.PROGRESS,
                    label = "Progress · Done",
                    steps = GlyphPatterns.completionBloomSequence(),
                    slot = EventSlot.PROGRESS_COMPLETE,
                    force = true,
                )
            },
        )

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 5. Sound & Room

private enum class SoundInputMode(val label: String) {
    MEDIA_VU("Media VU"),
    ROOM_MIC("Room Mic"),
    SYNTH_BEAT("Synth Beat"),
}

@Composable
fun SoundRoomSheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
    onRequestMicPermission: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(SoundInputMode.SYNTH_BEAT) }
    var running by remember { mutableStateOf(false) }
    var liveLabel by remember { mutableStateOf("Ready") }

    fun stopSound() {
        running = false
        GlyphEngine.releaseIfOwner(GlyphOwner.SOUND)
    }

    @SuppressLint("MissingPermission")
    fun startSound(selectedMode: SoundInputMode) {
        val needsMic = selectedMode != SoundInputMode.SYNTH_BEAT
        if (needsMic && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onRequestMicPermission()
            return
        }
        running = true
        GlyphEngine.runExclusive(GlyphOwner.SOUND, "Sound · ${selectedMode.label}") {
            var visualizer: Visualizer? = null
            var recorder: AudioRecord? = null
            var peakHoldIdx = 5
            var peakHoldTime = 0L
            val start = SystemClock.elapsedRealtime()
            val pcmBuf = ShortArray(1024)
            var fftBuf = ByteArray(1024)

            try {
                if (selectedMode == SoundInputMode.MEDIA_VU) {
                    visualizer = runCatching {
                        Visualizer(0).apply {
                            captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
                            fftBuf = ByteArray(captureSize)
                            enabled = true
                        }
                    }.getOrNull()
                    if (visualizer == null) liveLabel = "Visualizer busy — Synth fallback"
                } else if (selectedMode == SoundInputMode.ROOM_MIC) {
                    val minBuf = AudioRecord.getMinBufferSize(44_100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(2048)
                    recorder = runCatching {
                        AudioRecord(MediaRecorder.AudioSource.MIC, 44_100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
                            .apply { startRecording() }
                    }.getOrNull()
                }

                while (coroutineContext.isActive && running) {
                    val cfg = GlyphPrefs.config.value
                    val sens = 0.6f + cfg.soundSensitivity * 2.2f
                    val now = SystemClock.elapsedRealtime()
                    val t = (now - start) / 1000f
                    var l = 0f; var r = 0f; var bass = 0f; var mid = 0f; var high = 0f

                    when {
                        selectedMode == SoundInputMode.MEDIA_VU && visualizer != null -> {
                            val ok = runCatching { visualizer.getFft(fftBuf) == Visualizer.SUCCESS }.getOrDefault(false)
                            if (ok) {
                                var bSum = 0f; var mSum = 0f; var hSum = 0f
                                val bins = (fftBuf.size / 2).coerceAtMost(128)
                                for (k in 1 until bins) {
                                    val mag = hypot(fftBuf[2 * k].toFloat(), fftBuf[2 * k + 1].toFloat()) / 128f
                                    when {
                                        k < 8 -> bSum += mag
                                        k < 32 -> mSum += mag
                                        else -> hSum += mag
                                    }
                                }
                                bass = (bSum / 7f * sens).coerceIn(0f, 1f)
                                mid = (mSum / 24f * sens).coerceIn(0f, 1f)
                                high = (hSum / 96f * sens * 1.4f).coerceIn(0f, 1f)
                                l = (bass * 0.55f + mid * 0.45f).coerceIn(0f, 1f)
                                r = (mid * 0.45f + high * 0.55f).coerceIn(0f, 1f)
                                liveLabel = "Media VU live"
                            }
                        }
                        selectedMode == SoundInputMode.ROOM_MIC && recorder != null -> {
                            val read = recorder.read(pcmBuf, 0, pcmBuf.size)
                            if (read > 0) {
                                var sumSq = 0.0; var zcr = 0
                                for (i in 0 until read) {
                                    val v = pcmBuf[i] / 32768.0
                                    sumSq += v * v
                                    if (i > 0 && (pcmBuf[i] >= 0) != (pcmBuf[i - 1] >= 0)) zcr++
                                }
                                val rms = sqrt(sumSq / read).toFloat()
                                val level = (rms * 4.2f * sens).coerceIn(0f, 1f)
                                val zRatio = (zcr.toFloat() / read).coerceIn(0f, 0.4f) / 0.4f
                                l = level
                                r = (level * (0.85f + 0.15f * sin(t * 6f))).coerceIn(0f, 1f)
                                bass = (level * (1f - zRatio * 0.6f)).coerceIn(0f, 1f)
                                mid = level
                                high = (level * (0.3f + zRatio * 0.9f)).coerceIn(0f, 1f)
                                liveLabel = "Room Mic · ${(level * 100).roundToInt()}%"
                            }
                        }
                        else -> {
                            val beatPhase = (t * (124f / 60f)) % 1f
                            val kick = kotlin.math.exp(-beatPhase * 5.2f)
                            val hatPhase = (t * (248f / 60f) + 0.5f) % 1f
                            val hat = kotlin.math.exp(-hatPhase * 8.5f) * 0.85f
                            val pad = (0.35f + 0.35f * sin(2.0 * PI * t * 0.55)).toFloat()
                            bass = (kick * sens * 0.65f).coerceIn(0f, 1f)
                            mid = (pad * sens * 0.65f).coerceIn(0f, 1f)
                            high = (hat * sens * 0.65f).coerceIn(0f, 1f)
                            l = (bass * 0.7f + mid * 0.3f).coerceIn(0f, 1f)
                            r = (high * 0.65f + mid * 0.35f).coerceIn(0f, 1f)
                            liveLabel = "Synth Beat · 124 BPM"
                        }
                    }

                    val avg = (l + r) * 0.5f
                    val curTop = (5 - (avg * 5.99f).toInt()).coerceIn(0, 5)
                    if (curTop <= peakHoldIdx || now - peakHoldTime > 420L) {
                        peakHoldIdx = curTop
                        peakHoldTime = now
                    }

                    val frame = GlyphPatterns.soundMappingFrame(
                        mapping = cfg.soundMapping,
                        levelL = l,
                        levelR = r,
                        bass = bass,
                        mid = mid,
                        high = high,
                        peakIdx = peakHoldIdx,
                        timeSec = t,
                    )
                    GlyphEngine.pushLiveFrame(GlyphOwner.SOUND, frame, "Sound · ${cfg.soundMapping.label}")
                    delay(45L)
                }
            } finally {
                running = false
                runCatching { visualizer?.enabled = false; visualizer?.release() }
                runCatching { recorder?.stop(); recorder?.release() }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopSound() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Sound & Room",
            subtitle = "Internal media Visualizer VU, Room Mic beater, or silent Synth Beat across 8 bar mappings.",
            onBack = onBack,
        )

        HardwareTwinHero(levels = levels, hwLevels = hwLevels, subtitle = liveLabel)

        SwissCard {
            Text(text = "Input source", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = SoundInputMode.entries,
                selected = mode,
                labelOf = { it.label },
                onSelect = { next ->
                    mode = next
                    if (running) startSound(next)
                },
            )
            Spacer(Modifier.height(14.dp))
            SwissSliderRow(
                label = "Sensitivity",
                valueText = "${(config.soundSensitivity * 100).roundToInt()}%",
                value = config.soundSensitivity,
                valueRange = 0.2f..1.0f,
                onValueChange = { s -> GlyphPrefs.update { it.copy(soundSensitivity = s) } },
            )
            Spacer(Modifier.height(14.dp))
            SwissButton(
                text = if (running) "Stop Visualizer" else "Start ${mode.label}",
                icon = if (running) GlyphIcons.Stop else GlyphIcons.Play,
                activeRed = running,
                primaryWhite = !running,
                onClick = { if (running) stopSound() else startSound(mode) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionLabel("8 Bar Mappings")
        SwissCard {
            PatternRadioList(
                items = SoundMapping.entries,
                selected = config.soundMapping,
                labelOf = { it.label },
                onSelectAndPreview = { m ->
                    GlyphPrefs.update { it.copy(soundMapping = m) }
                    if (!running) {
                        GlyphEngine.runExclusive(GlyphOwner.PREVIEW, "Preview · ${m.label}") {
                            val start = SystemClock.elapsedRealtime()
                            while (coroutineContext.isActive) {
                                val elapsed = SystemClock.elapsedRealtime() - start
                                if (elapsed > 1600L) break
                                val t = elapsed / 1000f
                                val env = abs(sin(PI * t * 2.2)).toFloat()
                                val frame = GlyphPatterns.soundMappingFrame(m, env, env * 0.8f, env, env * 0.7f, env * 0.5f, 1, t)
                                GlyphEngine.pushLiveFrame(GlyphOwner.PREVIEW, frame, "Preview · ${m.label}")
                                delay(50L)
                            }
                        }
                    }
                },
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 6. Shake Peek

@Composable
fun ShakePeekSheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val battery by GlyphMonitorService.telemetry.collectAsState()

    DisposableEffect(Unit) {
        GlyphMonitorService.refreshSnapshot(context)
        onDispose { GlyphEngine.releaseIfOwner(GlyphOwner.SHAKE_PEEK) }
    }

    fun previewShake(style: ShakePeekStyle = config.shakePeekStyle, ignoreCustom: Boolean = false) {
        val custom = if (ignoreCustom) null else config.savedCustomSlotFor(EventSlot.SHAKE_PEEK)
        val seq = if (custom != null) {
            GlyphPatterns.composerSlotToSteps(custom, GlyphStep.Cue.SHAKE_PEEK)
        } else {
            GlyphPatterns.shakePeekSequence(style, battery.pct, battery.tempC, config.shakeHoldMs.coerceAtMost(2000L))
        }
        val title = custom?.let { "Custom · ${it.name}" } ?: "Shake · ${style.label}"
        GlyphEngine.playEventSequence(
            owner = GlyphOwner.SHAKE_PEEK,
            label = title,
            steps = seq,
            slot = EventSlot.SHAKE_PEEK,
            force = true,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Shake Peek",
            subtitle = "Face-down shake gesture that reveals battery & thermal telemetry on A1–A6 with smooth phosphor melt.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = "Hold ${String.format(Locale.US, "%.1fs", config.shakeHoldMs / 1000f)} · Battery ${battery.pct}%",
        )

        SwissCard {
            SwissSwitchRow(
                title = "Face-down Shake Peek",
                subtitle = "Triggers only when Phone (4a) rests screen-down with the Glyph Bar facing up.",
                checked = config.shakePeekEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(shakePeekEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Hold duration", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(1500L, 2500L, 4000L),
                selected = config.shakeHoldMs,
                labelOf = { String.format(Locale.US, "%.1fs", it / 1000f) },
                onSelect = { ms -> GlyphPrefs.update { it.copy(shakeHoldMs = ms) } },
            )
            Spacer(Modifier.height(14.dp))
            SwissSliderRow(
                label = "Shake sensitivity",
                valueText = "${(config.shakeSensitivity * 100).roundToInt()}%",
                value = config.shakeSensitivity,
                valueRange = 0.1f..1.0f,
                onValueChange = { s -> GlyphPrefs.update { it.copy(shakeSensitivity = s) } },
            )
        }

        SectionLabel("8 Peek Styles")
        SwissCard {
            PatternRadioList(
                items = ShakePeekStyle.entries,
                selected = config.shakePeekStyle,
                labelOf = { it.label },
                onSelectAndPreview = { style ->
                    GlyphPrefs.update { it.copy(shakePeekStyle = style) }
                    GlyphPrefs.updateTuning(EventSlot.SHAKE_PEEK) { it.copy(customPatternSlot = null) }
                    previewShake(style, ignoreCustom = true)
                },
            )
        }

        SectionLabel("Shake Peek Sound, Custom Slot & Haptics")
        EventTuningCard(
            slot = EventSlot.SHAKE_PEEK,
            config = config,
            allowCustomComposerPattern = true,
            liveTestLabel = "Test Shake Peek",
            onLiveTest = { previewShake() },
        )

        Spacer(Modifier.height(24.dp))
    }
}
