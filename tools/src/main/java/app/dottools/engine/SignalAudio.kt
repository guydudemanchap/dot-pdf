package app.dottools.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.LoudnessEnhancer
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
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Pure-PCM in-phase dual-mono stereo synthesis engine for Nothing Phone (4a) dual speakers:
 *  1. Rescue Whistle — Fox-40 dual-tone pea-whistle (2850 + 3150 Hz) with 38 Hz AM trill,
 *     hard-clipped odd harmonics normalized to -0.3 dBFS, and LoudnessEnhancer (+10 dB).
 *  2. Siren Sweep — hard-driven in-phase square + sawtooth sweep across 1.8–3.8 kHz.
 *  3. Speaker Water Eject — clean 165 Hz pulsed sine wave for IP64 grilles.
 *  4. Reference Pitch Pipe — clean pure sine synced to Settings.a4.
 *  5. 200 ms Emergency Buzzer — strictly in-phase dual-mono alternating dissonant pairs
 *     (2950 + 3670 Hz <-> 3300 + 4100 Hz) synced to 200 ms Flash + Glyph weave.
 *
 * Alarm modes auto-max STREAM_ALARM on start and strictly restore prior volume on stop.
 */
object SignalAudio {
    enum class Mode(val label: String) {
        RESCUE("Rescue"),
        SIREN("Siren"),
        EJECT("Eject"),
        PITCH("Pitch"),
        BUZZER("Buzzer"),
    }

    private const val SAMPLE_RATE = 44_100
    private const val NORM_CEILING = 0.966 // -0.3 dBFS
    private const val DC_ALPHA = 0.995
    private const val RAMP_SAMPLES = 352 // ~8 ms click-free attack/release
    private const val ENHANCER_GAIN_MB = 1000 // +10 dB target gain

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _activeMode = MutableStateFlow<Mode?>(null)
    val activeMode: StateFlow<Mode?> = _activeMode

    private val _buzzerStrobePhase = MutableStateFlow(false)
    val buzzerStrobePhase: StateFlow<Boolean> = _buzzerStrobePhase

    private var audioManager: AudioManager? = null
    private val volumeLock = Any()
    private var savedAlarmVolume: Int? = null

    @Volatile private var running = false
    private var audioThread: Thread? = null
    private var strobeJob: Job? = null
    @Volatile private var activeEnhancer: LoudnessEnhancer? = null

    fun init(context: Context) {
        audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    }

    private fun boostAlarmVolume() {
        val am = audioManager ?: return
        synchronized(volumeLock) {
            runCatching {
                if (savedAlarmVolume == null) {
                    savedAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
                }
                val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
            }
        }
    }

    private fun restoreAlarmVolume() {
        val am = audioManager ?: return
        synchronized(volumeLock) {
            val prev = savedAlarmVolume ?: return
            savedAlarmVolume = null
            runCatching {
                am.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0)
            }
        }
    }

    private fun attachEnhancer(track: AudioTrack): LoudnessEnhancer? = runCatching {
        LoudnessEnhancer(track.audioSessionId).apply {
            setTargetGain(ENHANCER_GAIN_MB)
            enabled = true
        }.also { activeEnhancer = it }
    }.getOrNull()

    private fun releaseEnhancer(enhancer: LoudnessEnhancer?) {
        runCatching {
            enhancer?.enabled = false
            enhancer?.release()
        }
        if (activeEnhancer === enhancer) activeEnhancer = null
    }

    private fun wrap(phase: Double): Double = phase - floor(phase)

    private fun square(phase: Double): Double = if (phase < 0.5) 1.0 else -1.0

    private fun sawtooth(phase: Double): Double = 2.0 * phase - 1.0

    /** Hard-driven square + sawtooth hybrid for Siren & Emergency Buzzer. */
    private fun harshHybrid(sqPhase: Double, sawPhase: Double): Double =
        (0.64 * square(sqPhase) + 0.58 * sawtooth(sawPhase)) * 1.85

    /**
     * Fox-40 pea-whistle synthesis:
     * Dual fundamentals (2850 Hz + 3150 Hz) + 3rd/5th odd harmonic bite + 38 Hz AM trill,
     * hard-saturated and normalized to -0.3 dBFS.
     */
    private fun fox40Sample(phaseA: Double, phaseB: Double, trillPhase: Double): Double {
        val a = 2.0 * PI * phaseA
        val b = 2.0 * PI * phaseB
        val fund = sin(a) + sin(b)
        val odd = 0.42 * (sin(3.0 * a) + sin(3.0 * b)) + 0.22 * (sin(5.0 * a) + sin(5.0 * b))
        val trill = 0.65 + 0.35 * sin(2.0 * PI * trillPhase)
        val driven = tanh((fund + odd) * 1.55) * trill
        return (driven * 1.08).coerceIn(-NORM_CEILING, NORM_CEILING)
    }

    private class DcBlocker {
        private var prevIn = 0.0
        private var prevOut = 0.0

        fun process(x: Double): Double {
            val clipped = x.coerceIn(-NORM_CEILING, NORM_CEILING)
            val y = clipped - prevIn + DC_ALPHA * prevOut
            prevIn = clipped
            prevOut = y
            return y.coerceIn(-NORM_CEILING, NORM_CEILING)
        }
    }

    fun startWhistle(mode: Mode, pitchHz: Float = 440f) {
        stop()
        _activeMode.value = mode
        running = true
        val isAlarm = mode == Mode.RESCUE || mode == Mode.SIREN
        if (isAlarm) boostAlarmVolume()
        GlyphBridge.fillZones(6)

        audioThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val usage = if (isAlarm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA
            val track = createStereoTrack(usage)
            if (track == null) {
                if (isAlarm) restoreAlarmVolume()
                return@Thread
            }
            val enhancer = if (isAlarm) attachEnhancer(track) else null
            val framesPerBuf = 512
            val buf = ShortArray(framesPerBuf * 2)
            var phaseA = 0.0
            var phaseB = 0.0
            var trillPhase = 0.0
            var frame = 0L
            val dc = DcBlocker()

            try {
                track.play()
                while (running) {
                    for (i in 0 until framesPerBuf) {
                        val env = if (frame < RAMP_SAMPLES) frame.toDouble() / RAMP_SAMPLES else 1.0
                        val raw = when (mode) {
                            Mode.RESCUE -> {
                                phaseA = wrap(phaseA + 2850.0 / SAMPLE_RATE)
                                phaseB = wrap(phaseB + 3150.0 / SAMPLE_RATE)
                                trillPhase = wrap(trillPhase + 38.0 / SAMPLE_RATE)
                                dc.process(fox40Sample(phaseA, phaseB, trillPhase))
                            }
                            Mode.SIREN -> {
                                val sweepPos = (frame % (SAMPLE_RATE * 8 / 10)).toDouble() / (SAMPLE_RATE * 8 / 10)
                                val tri = if (sweepPos < 0.5) sweepPos * 2.0 else (1.0 - sweepPos) * 2.0
                                val fSq = 1800.0 + 1850.0 * tri
                                val fSaw = fSq * 1.245
                                phaseA = wrap(phaseA + fSq / SAMPLE_RATE)
                                phaseB = wrap(phaseB + fSaw / SAMPLE_RATE)
                                dc.process(harshHybrid(phaseA, phaseB))
                            }
                            Mode.EJECT -> {
                                phaseA = wrap(phaseA + 165.0 / SAMPLE_RATE)
                                val cycleLen = SAMPLE_RATE * 8 / 10
                                val onLen = SAMPLE_RATE * 6 / 10
                                val pos = (frame % cycleLen).toInt()
                                val gate = when {
                                    pos < RAMP_SAMPLES -> pos.toDouble() / RAMP_SAMPLES
                                    pos < onLen - RAMP_SAMPLES -> 1.0
                                    pos < onLen -> (onLen - pos).toDouble() / RAMP_SAMPLES
                                    else -> 0.0
                                }
                                sin(2.0 * PI * phaseA) * gate * 0.92
                            }
                            Mode.PITCH -> {
                                phaseA = wrap(phaseA + pitchHz.toDouble() / SAMPLE_RATE)
                                sin(2.0 * PI * phaseA) * 0.65
                            }
                            Mode.BUZZER -> 0.0
                        }
                        // Strictly in-phase dual-mono stereo for constructive summation across Phone (4a) speakers
                        val pcm = (raw * env * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        buf[i * 2] = pcm
                        buf[i * 2 + 1] = pcm
                        frame++
                    }
                    track.write(buf, 0, buf.size)
                }
                // Click-free fade-out tail
                for (i in 0 until RAMP_SAMPLES) {
                    val fade = 1.0 - i.toDouble() / RAMP_SAMPLES
                    val pcm = (buf[(i % framesPerBuf) * 2] * fade).toInt().coerceIn(-32767, 32767).toShort()
                    buf[i * 2] = pcm
                    buf[i * 2 + 1] = pcm
                }
                track.write(buf, 0, RAMP_SAMPLES * 2)
            } finally {
                releaseEnhancer(enhancer)
                runCatching { track.stop(); track.release() }
            }
        }, "dot-signal-audio").apply { isDaemon = true; start() }
    }

    /**
     * 200 ms Emergency Buzzer:
     * In-phase dual-mono stereo alternating dissonant pairs (2950 + 3670 Hz <-> 3300 + 4100 Hz)
     * with LoudnessEnhancer (+10 dB), synced to 200 ms Flash + Glyph Bar weave.
     */
    fun startBuzzer() {
        stop()
        _activeMode.value = Mode.BUZZER
        running = true
        boostAlarmVolume()

        strobeJob = scope.launch {
            var phase = false
            while (isActive && running) {
                phase = !phase
                _buzzerStrobePhase.value = phase
                runCatching { Torch.pulseBuzzer(phase) }
                delay(200L)
            }
        }

        audioThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val track = createStereoTrack(AudioAttributes.USAGE_ALARM)
            if (track == null) {
                restoreAlarmVolume()
                return@Thread
            }
            val enhancer = attachEnhancer(track)
            val framesPerBuf = 512
            val buf = ShortArray(framesPerBuf * 2)
            var phaseA = 0.0
            var phaseB = 0.0
            var frame = 0L
            val dc = DcBlocker()

            try {
                track.play()
                while (running) {
                    val high = _buzzerStrobePhase.value
                    val fSq = if (high) 3300.0 else 2950.0
                    val fSaw = if (high) 4100.0 else 3670.0
                    for (i in 0 until framesPerBuf) {
                        val env = if (frame < RAMP_SAMPLES) frame.toDouble() / RAMP_SAMPLES else 1.0
                        phaseA = wrap(phaseA + fSq / SAMPLE_RATE)
                        phaseB = wrap(phaseB + fSaw / SAMPLE_RATE)
                        val sample = dc.process(harshHybrid(phaseA, phaseB)) * env
                        val pcm = (sample * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        buf[i * 2] = pcm
                        buf[i * 2 + 1] = pcm
                        frame++
                    }
                    track.write(buf, 0, buf.size)
                }
            } finally {
                releaseEnhancer(enhancer)
                runCatching { track.stop(); track.release() }
            }
        }, "dot-emergency-buzzer").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        strobeJob?.cancel()
        strobeJob = null
        audioThread?.let { runCatching { it.join(140) } }
        audioThread = null
        releaseEnhancer(activeEnhancer)
        if (_activeMode.value == Mode.BUZZER) {
            runCatching { Torch.pulseOutput(false) }
        }
        _activeMode.value = null
        _buzzerStrobePhase.value = false
        GlyphBridge.off()
        restoreAlarmVolume()
    }

    private fun createStereoTrack(usage: Int): AudioTrack? = runCatching {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)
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
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }.getOrNull()
}
