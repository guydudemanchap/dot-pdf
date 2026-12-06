package app.dottools.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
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
import kotlin.math.floor
import kotlin.math.sin

/**
 * Pure-PCM stereo audio synthesis engine:
 *  1. Rescue Whistle — raw hard-driven square + sawtooth piezo scream (2950 + 3670 Hz) with 18 Hz FM flutter
 *  2. Siren Sweep — raw hard-driven square + sawtooth hybrid sweep across the 1.8–3.8 kHz alert band
 *  3. Speaker Water Eject — clean 165 Hz pulsed sine wave for IP64 grilles
 *  4. Reference Pitch Pipe — clean pure sine synced to Settings.a4
 *  5. 200 ms Emergency Buzzer — stereo L/R phase-offset alternating dissonant pairs
 *     (2950 + 3670 Hz <-> 3300 + 4100 Hz) synced to 200 ms Flash + Glyph weave (A1+A3+A5 <-> A2+A4+A6)
 *
 * Alarm modes auto-max STREAM_ALARM on start and strictly restore the prior alarm volume on stop.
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
    private const val HARD_CLAMP = 0.98
    private const val DC_ALPHA = 0.995
    private const val STEREO_SQ_OFFSET = 0.19
    private const val STEREO_SAW_OFFSET = 0.31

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

    private fun wrap(phase: Double): Double = phase - floor(phase)

    private fun square(phase: Double): Double = if (phase < 0.5) 1.0 else -1.0

    private fun sawtooth(phase: Double): Double = 2.0 * phase - 1.0

    /** Hard-driven square + sawtooth hybrid (~3 dB higher RMS than sine at the same peak). */
    private fun harshHybrid(sqPhase: Double, sawPhase: Double): Double =
        (0.64 * square(sqPhase) + 0.58 * sawtooth(sawPhase)) * 1.85

    private class DcBlocker {
        private var prevIn = 0.0
        private var prevOut = 0.0

        fun process(x: Double): Double {
            val clipped = x.coerceIn(-HARD_CLAMP, HARD_CLAMP)
            val y = clipped - prevIn + DC_ALPHA * prevOut
            prevIn = clipped
            prevOut = y
            return y.coerceIn(-HARD_CLAMP, HARD_CLAMP)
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
            val framesPerBuf = 512
            val buf = ShortArray(framesPerBuf * 2)
            var phaseA = 0.0
            var phaseB = 0.0
            var frame = 0L
            val dcL = DcBlocker()
            val dcR = DcBlocker()

            try {
                track.play()
                while (running) {
                    for (i in 0 until framesPerBuf) {
                        val left: Double
                        val right: Double
                        when (mode) {
                            Mode.RESCUE -> {
                                // Dissonant piezo scream: 2950 Hz square + 3670 Hz sawtooth with fast 18 Hz FM flutter
                                val flutter = sin(2.0 * PI * 18.0 * frame / SAMPLE_RATE)
                                val fSq = 2950.0 + 75.0 * flutter
                                val fSaw = 3670.0 + 92.0 * flutter
                                phaseA = wrap(phaseA + fSq / SAMPLE_RATE)
                                phaseB = wrap(phaseB + fSaw / SAMPLE_RATE)
                                left = dcL.process(harshHybrid(phaseA, phaseB))
                                right = dcR.process(harshHybrid(wrap(phaseA + STEREO_SQ_OFFSET), wrap(phaseB + STEREO_SAW_OFFSET)))
                            }
                            Mode.SIREN -> {
                                // Harsh square + sawtooth siren sweep (1800 <-> 3800 Hz + dissonant upper voice)
                                val sweepPos = (frame % (SAMPLE_RATE * 8 / 10)).toDouble() / (SAMPLE_RATE * 8 / 10)
                                val tri = if (sweepPos < 0.5) sweepPos * 2.0 else (1.0 - sweepPos) * 2.0
                                val fSq = 1800.0 + 1850.0 * tri
                                val fSaw = fSq * 1.245 // minor-third / tritone bite across the sweep
                                phaseA = wrap(phaseA + fSq / SAMPLE_RATE)
                                phaseB = wrap(phaseB + fSaw / SAMPLE_RATE)
                                left = dcL.process(harshHybrid(phaseA, phaseB))
                                right = dcR.process(harshHybrid(wrap(phaseA + STEREO_SQ_OFFSET), wrap(phaseB + STEREO_SAW_OFFSET)))
                            }
                            Mode.EJECT -> {
                                // Clean 165 Hz water-eject sine wave, pulsed 600 ms on / 200 ms off
                                phaseA = wrap(phaseA + 165.0 / SAMPLE_RATE)
                                val cycle = (frame % (SAMPLE_RATE * 8 / 10))
                                val gate = if (cycle < SAMPLE_RATE * 6 / 10) 1.0 else 0.0
                                val s = sin(2.0 * PI * phaseA) * gate * 0.92
                                left = s
                                right = s
                            }
                            Mode.PITCH -> {
                                // Clean pure reference sine wave
                                phaseA = wrap(phaseA + pitchHz.toDouble() / SAMPLE_RATE)
                                val s = sin(2.0 * PI * phaseA) * 0.65
                                left = s
                                right = s
                            }
                            Mode.BUZZER -> {
                                left = 0.0
                                right = 0.0
                            }
                        }
                        buf[i * 2] = (left * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        buf[i * 2 + 1] = (right * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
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
     * 200 ms Emergency Buzzer:
     * Hard-driven stereo square + sawtooth alternating dissonant pairs
     * (2950 + 3670 Hz <-> 3300 + 4100 Hz) with L/R phase offset, synced to
     * 200 ms Flash + Phone (4a) Glyph Bar weave (A1+A3+A5 <-> A2+A4+A6) + Red/White screen strobe.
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
            val framesPerBuf = 512
            val buf = ShortArray(framesPerBuf * 2)
            var phaseA = 0.0
            var phaseB = 0.0
            val dcL = DcBlocker()
            val dcR = DcBlocker()

            try {
                track.play()
                while (running) {
                    val high = _buzzerStrobePhase.value
                    val fSq = if (high) 3300.0 else 2950.0
                    val fSaw = if (high) 4100.0 else 3670.0
                    for (i in 0 until framesPerBuf) {
                        phaseA = wrap(phaseA + fSq / SAMPLE_RATE)
                        phaseB = wrap(phaseB + fSaw / SAMPLE_RATE)
                        val left = dcL.process(harshHybrid(phaseA, phaseB))
                        val right = dcR.process(harshHybrid(wrap(phaseA + STEREO_SQ_OFFSET), wrap(phaseB + STEREO_SAW_OFFSET)))
                        buf[i * 2] = (left * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        buf[i * 2 + 1] = (right * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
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
