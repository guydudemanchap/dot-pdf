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
import app.glyph4a.ui.FineTuneCard
import app.glyph4a.ui.GeistSans
import app.glyph4a.ui.GlyphIcons
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.PatternRadioList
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
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val listenerConnected by GlyphProgressListenerService.connected.collectAsState()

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
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(
            title = "Volume & Progress",
            subtitle = "Exact 2-level/click volume mirror (never an end-chime) and numeric progress bar mirroring.",
            onBack = onBack,
        )

        SectionLabel("Volume Mirror (0–15)")
        SwissCard {
            SwissSwitchRow(
                title = "Volume Mirror",
                subtitle = "Zero end-chime at 0% or 100%.",
                checked = config.volumeMirrorEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(volumeMirrorEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(10.dp))
            SwissSwitchRow(
                title = "14 ms Acoustic Tick",
                subtitle = "Optional subtle step tick (strictly zero end-chime).",
                checked = config.volumeMechanicalTick,
                onCheckedChange = { tick -> GlyphPrefs.update { it.copy(volumeMechanicalTick = tick) } },
            )
            Spacer(Modifier.height(14.dp))
            SwissSliderRow(
                label = "Test Volume",
                valueText = "$testVol / 15",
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

        SectionLabel("Live Progress")
        SwissCard {
            SwissSwitchRow(
                title = "Numeric progress notifications",
                subtitle = "Mirrors active delivery, download, and timer progress bars.",
                checked = config.progressMirrorEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(progressMirrorEnabled = enabled) }
                    if (!enabled) GlyphEngine.releaseIfOwner(GlyphOwner.PROGRESS)
                },
            )
            Spacer(Modifier.height(12.dp))
            SwissButton(
                text = if (listenerConnected) "Notification Access Active" else "Grant Notification Access",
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
                label = "Progress Demo",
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

        SoundPickerRow(
            slot = EventSlot.PROGRESS_COMPLETE,
            sound = config.soundFor(EventSlot.PROGRESS_COMPLETE),
        )

        FineTuneCard(
            slot = EventSlot.PROGRESS_COMPLETE,
            config = config,
        )

        Spacer(Modifier.height(28.dp))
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
    onRequestMicPermission: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(SoundInputMode.SYNTH_BEAT) }
    var running by remember { mutableStateOf(false) }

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
                    delay(40L)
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
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(
            title = "Sound & Room",
            subtitle = "Internal media Visualizer VU, Room Mic beater, or silent Synth Beat across 8 bar mappings.",
            onBack = onBack,
        )

        SwissCard {
            Text(text = "Input source", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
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

        SectionLabel("Bar Mapping")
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
                                delay(45L)
                            }
                        }
                    }
                },
            )
        }

        Spacer(Modifier.height(28.dp))
    }
}

// ------------------------------------------------------------------ 6. Shake Peek

@Composable
fun ShakePeekSheet(
    config: GlyphConfig,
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
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(
            title = "Shake Peek",
            subtitle = "Face-down shake gesture that reveals battery & thermal status on A1–A6 without waking the screen.",
            onBack = onBack,
        )

        // 1. Primary Enable, Hold & Sensitivity
        SwissCard {
            SwissSwitchRow(
                title = "Face-down Shake Peek",
                subtitle = "Battery ${battery.pct}% · Hold ${String.format(Locale.US, "%.1fs", config.shakeHoldMs / 1000f)}",
                checked = config.shakePeekEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(shakePeekEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Hold duration", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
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

        // 2. Peek Style Selector
        SectionLabel("Peek Style")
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
            Spacer(Modifier.height(14.dp))
            SwissButton(
                text = "Test Shake Peek",
                icon = GlyphIcons.Play,
                primaryWhite = true,
                onClick = { previewShake() },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 3. Primary Sound Row
        SoundPickerRow(
            slot = EventSlot.SHAKE_PEEK,
            sound = config.soundFor(EventSlot.SHAKE_PEEK),
        )

        // 4. Collapsible Fine-Tune
        FineTuneCard(
            slot = EventSlot.SHAKE_PEEK,
            config = config,
            allowCustomComposerPattern = true,
        )

        Spacer(Modifier.height(28.dp))
    }
}
