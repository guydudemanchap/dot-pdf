package app.dottools.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import app.dottools.hardware.GlyphBridge
import app.dottools.sensors.Torch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure-PCM audio synthesis engine for:
 *  1. Rescue Whistle (3150 Hz + 3450 Hz dual-tone pea-less safety whistle)
 *  2. Speaker Water Eject (165 Hz pulsed wave for IP64 grilles)
 *  3. Reference Pitch Pipe (pure sine synced to Settings.a4)
 *  4. 200ms Emergency Buzzer (USAGE_ALARM alternating dual-tone siren + Flash + Glyph Bar A1..A6)
 */
object SignalAudio {
    enum class Mode(val label: String) {
        RESCUE("Rescue"),
        EJECT("Eject"),
        PITCH("Pitch"),
        BUZZER("Buzzer"),
    }

    private const val SAMPLE_RATE = 44_100
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _activeMode = MutableStateFlow<Mode?>(null)
    val activeMode: StateFlow<Mode?> = _activeMode

    private val _buzzerStrobePhase = MutableStateFlow(false)
    val buzzerStrobePhase: StateFlow<Boolean> = _buzzerStrobePhase

    @Volatile private var running = false
    private var audioThread: Thread? = null
    private var strobeJob: Job? = null

    fun startWhistle(mode: Mode, pitchHz: Float = 440f) {
        stop()
        _activeMode.value = mode
        running = true
        GlyphBridge.fillZones(6)

        audioThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val usage = if (mode == Mode.RESCUE) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA
            val track = createTrack(usage) ?: return@Thread
            val buf = ShortArray(1024)
            var phaseA = 0.0
            var phaseB = 0.0
            var frame = 0L

            try {
                track.play()
                while (running) {
                    for (i in buf.indices) {
                        val sample = when (mode) {
                            Mode.RESCUE -> {
                                // Fox 40-inspired beating dual-tone (3150 Hz + 3450 Hz)
                                phaseA += 2.0 * PI * 3150.0 / SAMPLE_RATE
                                phaseB += 2.0 * PI * 3450.0 / SAMPLE_RATE
                                (sin(phaseA) * 0.5 + sin(phaseB) * 0.5) * 0.95
                            }
                            Mode.EJECT -> {
                                // 165 Hz water-eject wave, pulsed 600ms on / 200ms off
                                phaseA += 2.0 * PI * 165.0 / SAMPLE_RATE
                                val cycle = (frame % (SAMPLE_RATE * 8 / 10))
                                val gate = if (cycle < SAMPLE_RATE * 6 / 10) 1.0 else 0.0
                                sin(phaseA) * gate * 0.92
                            }
                            Mode.PITCH -> {
                                phaseA += 2.0 * PI * pitchHz.toDouble() / SAMPLE_RATE
                                sin(phaseA) * 0.65
                            }
                            Mode.BUZZER -> 0.0
                        }
                        buf[i] = (sample * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        frame++
                    }
                    track.write(buf, 0, buf.size)
                }
            } finally {
                runCatching { track.stop(); track.release() }
            }
        }, "dot-signal-audio").apply { isDaemon = true; start() }
    }

    /**
     * 200ms Emergency Buzzer:
     * Drives maximum-loudness alternating piercing alarm tones via USAGE_ALARM while
     * strobing rear Flash + Phone (4a) Glyph Bar A1..A6 every 200ms.
     */
    fun startBuzzer() {
        stop()
        _activeMode.value = Mode.BUZZER
        running = true

        strobeJob = scope.launch {
            var phase = false
            while (isActive && running) {
                phase = !phase
                _buzzerStrobePhase.value = phase
                runCatching {
                    if (phase) {
                        if (!Torch.on.value) Torch.toggle()
                        GlyphBridge.fillZones(6)
                    } else {
                        if (Torch.on.value) Torch.toggle()
                        GlyphBridge.off()
                    }
                }
                delay(200L)
            }
        }

        audioThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val track = createTrack(AudioAttributes.USAGE_ALARM) ?: return@Thread
            val buf = ShortArray(1024)
            var phaseA = 0.0
            var phaseB = 0.0

            try {
                track.play()
                while (running) {
                    val high = _buzzerStrobePhase.value
                    val f1 = if (high) 3200.0 else 2750.0
                    val f2 = if (high) 3520.0 else 3050.0
                    for (i in buf.indices) {
                        phaseA += 2.0 * PI * f1 / SAMPLE_RATE
                        phaseB += 2.0 * PI * f2 / SAMPLE_RATE
                        // Hard-clipped harmonic-rich alarm wave for maximum acoustic cut-through
                        val raw = (sin(phaseA) + sin(phaseB) + 0.35 * sin(phaseA * 3.0)) * 0.55
                        buf[i] = (raw.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
                    }
                    track.write(buf, 0, buf.size)
                }
            } finally {
                runCatching { track.stop(); track.release() }
            }
        }, "dot-emergency-buzzer").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        strobeJob?.cancel()
        strobeJob = null
        audioThread?.let { runCatching { it.join(120) } }
        audioThread = null
        if (_activeMode.value == Mode.BUZZER && Torch.on.value) {
            runCatching { Torch.toggle() }
        }
        _activeMode.value = null
        _buzzerStrobePhase.value = false
        GlyphBridge.off()
    }

    private fun createTrack(usage: Int): AudioTrack? = runCatching {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(2048)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }.getOrNull()
}
