package app.dottools.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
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
 * Pure-PCM dead-in-phase dual-mono stereo synthesis engine for Nothing Phone (4a) dual speakers:
 *  1. Rescue Whistle — 3-tone acoustic resonance chord (2780 + 3140 + 3620 Hz), soft-saturated
 *     tanh(3.5 * x) with 36 Hz Fox-40 pea-trill, chained through LoudnessEnhancer (+1200 mB)
 *     and DynamicsProcessing (API 28+ multi-band 0 dB ceiling limiter, fast attack).
 *  2. Siren Sweep — sweeping 2400–4000 Hz soft-saturated dead-in-phase rescue siren.
 *  3. Speaker Water Eject — clean 165 Hz pulsed sine wave for IP64 grilles.
 *  4. Reference Pitch Pipe — clean pure sine synced to Settings.a4.
 *  5. 200 ms Emergency Buzzer — alternating dissonant pairs synced to 200 ms Flash + Glyph weave.
 *
 * Alarm modes route through USAGE_ALARM + CONTENT_TYPE_SONIFICATION on STREAM_ALARM with
 * strict max-volume save/restore.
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
    private const val ENHANCER_GAIN_MB = 1200 // +12 dB target gain

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _activeMode = MutableStateFlow<Mode?>(null)
    val activeMode: StateFlow<Mode?> = _activeMode

    private val _buzzerStrobePhase = MutableStateFlow(false)
    val buzzerStrobePhase: StateFlow<Boolean> = _buzzerStrobePhase

    private val _alarmMaxActive = MutableStateFlow(false)
    val alarmMaxActive: StateFlow<Boolean> = _alarmMaxActive

    private val _dspBoostActive = MutableStateFlow(false)
    val dspBoostActive: StateFlow<Boolean> = _dspBoostActive

    private var audioManager: AudioManager? = null
    private val volumeLock = Any()
    private var savedAlarmVolume: Int? = null

    @Volatile private var running = false
    private var audioThread: Thread? = null
    private var strobeJob: Job? = null
    @Volatile private var activeEnhancer: LoudnessEnhancer? = null
    @Volatile private var activeLimiter: DynamicsProcessing? = null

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
                _alarmMaxActive.value = true
            }
        }
    }

    private fun restoreAlarmVolume() {
        _alarmMaxActive.value = false
        val am = audioManager ?: return
        synchronized(volumeLock) {
            val prev = savedAlarmVolume ?: return
            savedAlarmVolume = null
            runCatching {
                am.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0)
            }
        }
    }

    private data class DspChain(
        val enhancer: LoudnessEnhancer?,
        val dynamics: DynamicsProcessing?,
    )

    private fun attachDsp(track: AudioTrack): DspChain {
        val sessionId = track.audioSessionId
        val enhancer = runCatching {
            LoudnessEnhancer(sessionId).apply {
                setTargetGain(ENHANCER_GAIN_MB)
                enabled = true
            }
        }.getOrNull()

        val dynamics = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2, // stereo channels
                    false, 0, // preEq
                    false, 0, // mbc
                    false, 0, // postEq
                    true,     // limiter enabled
                ).build()
                DynamicsProcessing(0, sessionId, cfg).apply {
                    val limiter = DynamicsProcessing.Limiter(
                        true,  // inUse
                        true,  // enabled
                        0,     // linkGroup
                        1.0f,  // attackTimeMs (fast)
                        45.0f, // releaseTimeMs
                        10.0f, // ratio
                        0.0f,  // threshold dB (0 dB ceiling)
                        3.0f,  // postGain dB
                    )
                    setLimiterAllChannelsTo(limiter)
                    enabled = true
                }
            }.getOrNull()
        } else {
            null
        }

        activeEnhancer = enhancer
        activeLimiter = dynamics
        _dspBoostActive.value = enhancer != null || dynamics != null
        return DspChain(enhancer, dynamics)
    }

    private fun releaseDsp(chain: DspChain?) {
        val enh = chain?.enhancer ?: activeEnhancer
        val dyn = chain?.dynamics ?: activeLimiter
        runCatching {
            enh?.enabled = false
            enh?.release()
        }
        runCatching {
            dyn?.enabled = false
            dyn?.release()
        }
        if (activeEnhancer === enh) activeEnhancer = null
        if (activeLimiter === dyn) activeLimiter = null
        _dspBoostActive.value = false
    }

    private fun wrap(phase: Double): Double = phase - floor(phase)

    private fun square(phase: Double): Double = if (phase < 0.5) 1.0 else -1.0

    private fun sawtooth(phase: Double): Double = 2.0 * phase - 1.0

    private fun harshHybrid(sqPhase: Double, sawPhase: Double): Double =
        (0.64 * square(sqPhase) + 0.58 * sawtooth(sawPhase)) * 1.85

    /**
     * Maximum-SPL Rescue Whistle synthesis:
     * Continuous 3-tone acoustic resonance chord (2780 + 3140 + 3620 Hz), soft-saturated
     * via tanh(3.5 * x) for maximum RMS density, modulated by a 36 Hz Fox-40 pea-trill.
     */
    internal fun rescueChordSample(p1: Double, p2: Double, p3: Double, trillPhase: Double): Double {
        val chord = (sin(2.0 * PI * p1) + sin(2.0 * PI * p2) + sin(2.0 * PI * p3)) / 3.0
        val trill = 0.68 + 0.32 * sin(2.0 * PI * trillPhase)
        return (tanh(3.5 * chord) * trill * NORM_CEILING).coerceIn(-NORM_CEILING, NORM_CEILING)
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
            val dsp = if (isAlarm) attachDsp(track) else null
            val framesPerBuf = 512
            val buf = ShortArray(framesPerBuf * 2)
            var p1 = 0.0
            var p2 = 0.0
            var p3 = 0.0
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
                                p1 = wrap(p1 + 2780.0 / SAMPLE_RATE)
                                p2 = wrap(p2 + 3140.0 / SAMPLE_RATE)
                                p3 = wrap(p3 + 3620.0 / SAMPLE_RATE)
                                trillPhase = wrap(trillPhase + 36.0 / SAMPLE_RATE)
                                dc.process(rescueChordSample(p1, p2, p3, trillPhase))
                            }
                            Mode.SIREN -> {
                                // Sweeping 2400–4000 Hz soft-saturated rescue siren
                                val sweepLen = SAMPLE_RATE * 7 / 10
                                val sweepPos = (frame % sweepLen).toDouble() / sweepLen
                                val tri = if (sweepPos < 0.5) sweepPos * 2.0 else (1.0 - sweepPos) * 2.0
                                val f1 = 2400.0 + 1600.0 * tri
                                val f2 = f1 * 1.125 // dissonant upper resonance voice
                                p1 = wrap(p1 + f1 / SAMPLE_RATE)
                                p2 = wrap(p2 + f2 / SAMPLE_RATE)
                                val mix = (sin(2.0 * PI * p1) + 0.72 * sin(2.0 * PI * p2)) * 0.58
                                dc.process(tanh(3.5 * mix) * NORM_CEILING)
                            }
                            Mode.EJECT -> {
                                p1 = wrap(p1 + 165.0 / SAMPLE_RATE)
                                val cycleLen = SAMPLE_RATE * 8 / 10
                                val onLen = SAMPLE_RATE * 6 / 10
                                val pos = (frame % cycleLen).toInt()
                                val gate = when {
                                    pos < RAMP_SAMPLES -> pos.toDouble() / RAMP_SAMPLES
                                    pos < onLen - RAMP_SAMPLES -> 1.0
                                    pos < onLen -> (onLen - pos).toDouble() / RAMP_SAMPLES
                                    else -> 0.0
                                }
                                sin(2.0 * PI * p1) * gate * 0.92
                            }
                            Mode.PITCH -> {
                                p1 = wrap(p1 + pitchHz.toDouble() / SAMPLE_RATE)
                                sin(2.0 * PI * p1) * 0.65
                            }
                            Mode.BUZZER -> 0.0
                        }
                        // Dead-in-phase dual-mono stereo for maximum constructive summation
                        val pcm = (raw * env * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        buf[i * 2] = pcm
                        buf[i * 2 + 1] = pcm
                        frame++
                    }
                    track.write(buf, 0, buf.size)
                }
                for (i in 0 until RAMP_SAMPLES) {
                    val fade = 1.0 - i.toDouble() / RAMP_SAMPLES
                    val pcm = (buf[(i % framesPerBuf) * 2] * fade).toInt().coerceIn(-32767, 32767).toShort()
                    buf[i * 2] = pcm
                    buf[i * 2 + 1] = pcm
                }
                track.write(buf, 0, RAMP_SAMPLES * 2)
            } finally {
                releaseDsp(dsp)
                runCatching { track.stop(); track.release() }
            }
        }, "dot-signal-audio").apply { isDaemon = true; start() }
    }

    /**
     * 200 ms Emergency Buzzer synced to 200 ms Flash + Glyph Bar weave.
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
            val dsp = attachDsp(track)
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
                releaseDsp(dsp)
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
        releaseDsp(null)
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
