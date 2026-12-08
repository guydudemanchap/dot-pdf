package app.glyph4a.hardware

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import app.glyph4a.core.FinaleSound
import app.glyph4a.core.LowBatterySound
import app.glyph4a.data.GlyphPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * Pure-PCM deterministic audio synthesizer for Glyph (4a).
 *
 * Strict Audio Discipline:
 * - Zero audio on app launch, idle screens, ambient views, or passive charging climb.
 * - Volume Mirror NEVER plays an end-chime at 100% or 0% (optional 14 ms dry mechanical tick only).
 * - Respects global `GlyphPrefs.config.value.sfxMuted`.
 */
object GlyphAudio {
    private const val SR = 44_100
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Pentatonic frequencies mapped to A1 (top, index 0) .. A6 (bottom, index 5)
    private val PENTATONIC_HZ = doubleArrayOf(587.33, 523.25, 440.0, 392.0, 329.63, 261.63)

    @Volatile private var refRunning = false
    private var refThread: Thread? = null
    private val activeRefTrack = AtomicReference<AudioTrack?>(null)

    private fun isMuted(): Boolean = GlyphPrefs.config.value.sfxMuted

    /** 14 ms subtle dry mechanical tick (only optional cue permitted for Volume Mirror). */
    fun playMechanicalTick() {
        if (isMuted()) return
        scope.launch {
            val n = (SR * 0.014).toInt() // 14 ms
            val pcm = ShortArray(n) { i ->
                val t = i.toDouble() / SR
                val env = exp(-t * 280.0) * (1.0 - exp(-t * 2400.0))
                val v = (sin(2.0 * PI * 1850.0 * t) * 0.65 + sin(2.0 * PI * 3200.0 * t) * 0.35) * env * 0.42
                (v * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            }
            playOneShot(pcm)
        }
    }

    fun playFinaleSound(sound: FinaleSound) {
        if (isMuted() || sound == FinaleSound.SILENT) return
        scope.launch {
            when (sound) {
                FinaleSound.WARM_CHORD -> {
                    val n = (SR * 0.56).toInt()
                    val freqs = doubleArrayOf(261.63, 329.63, 392.0, 493.88, 587.33)
                    val pcm = ShortArray(n) { i ->
                        val t = i.toDouble() / SR
                        val env = (1.0 - exp(-t * 45.0)) * exp(-t * 5.2)
                        var sum = 0.0
                        for (f in freqs) sum += sin(2.0 * PI * f * t)
                        val v = (sum / freqs.size) * env * 0.55
                        (v * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                    }
                    playOneShot(pcm)
                }
                FinaleSound.DUAL_CHIME -> {
                    val n = (SR * 0.42).toInt()
                    val split = (SR * 0.14).toInt()
                    val pcm = ShortArray(n) { i ->
                        val t = i.toDouble() / SR
                        val v1 = sin(2.0 * PI * 523.25 * t) * exp(-t * 9.0) * (1.0 - exp(-t * 160.0))
                        val v2 = if (i >= split) {
                            val t2 = (i - split).toDouble() / SR
                            sin(2.0 * PI * 783.99 * t2) * exp(-t2 * 7.5) * (1.0 - exp(-t2 * 160.0))
                        } else {
                            0.0
                        }
                        val v = (v1 * 0.45 + v2 * 0.50) * 0.55
                        (v * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                    }
                    playOneShot(pcm)
                }
                FinaleSound.TACTILE_CLICK -> playMechanicalTick()
                FinaleSound.SILENT -> Unit
            }
        }
    }

    fun playLowBatterySound(sound: LowBatterySound) {
        if (isMuted() || sound == LowBatterySound.SILENT) return
        scope.launch {
            when (sound) {
                LowBatterySound.SOFT_DOUBLE_TAP -> {
                    val n = (SR * 0.22).toInt()
                    val tap2 = (SR * 0.095).toInt()
                    val pcm = ShortArray(n) { i ->
                        val t1 = i.toDouble() / SR
                        val p1 = sin(2.0 * PI * 420.0 * t1) * exp(-t1 * 65.0) * (1.0 - exp(-t1 * 900.0))
                        val p2 = if (i >= tap2) {
                            val t2 = (i - tap2).toDouble() / SR
                            sin(2.0 * PI * 360.0 * t2) * exp(-t2 * 60.0) * (1.0 - exp(-t2 * 900.0))
                        } else {
                            0.0
                        }
                        val v = (p1 + p2) * 0.52
                        (v * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                    }
                    playOneShot(pcm)
                }
                LowBatterySound.WARM_LOW_PULSE -> {
                    val n = (SR * 0.28).toInt()
                    val pcm = ShortArray(n) { i ->
                        val t = i.toDouble() / SR
                        val env = (1.0 - exp(-t * 50.0)) * exp(-t * 9.5)
                        val v = (sin(2.0 * PI * 220.0 * t) * 0.7 + sin(2.0 * PI * 330.0 * t) * 0.3) * env * 0.50
                        (v * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                    }
                    playOneShot(pcm)
                }
                LowBatterySound.SILENT -> Unit
            }
        }
    }

    fun playMetronomeClick(accent: Boolean) {
        if (isMuted()) return
        scope.launch {
            val n = (SR * 0.022).toInt()
            val freq = if (accent) 1320.0 else 860.0
            val pcm = ShortArray(n) { i ->
                val t = i.toDouble() / SR
                val env = exp(-t * 190.0) * (1.0 - exp(-t * 2200.0))
                val v = sin(2.0 * PI * freq * t) * env * (if (accent) 0.62 else 0.42)
                (v * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            }
            playOneShot(pcm)
        }
    }

    fun playPentatonicNote(barIndex: Int, durationSec: Double = 0.20) {
        if (isMuted()) return
        val hz = PENTATONIC_HZ[barIndex.coerceIn(0, 5)]
        scope.launch {
            val n = (SR * durationSec).toInt().coerceAtLeast(256)
            val pcm = ShortArray(n) { i ->
                val t = i.toDouble() / SR
                val env = (1.0 - exp(-t * 140.0)) * exp(-t * 10.5)
                val v = (sin(2.0 * PI * hz * t) * 0.8 + sin(2.0 * PI * hz * 2.0 * t) * 0.2) * env * 0.48
                (v * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            }
            playOneShot(pcm)
        }
    }

    /** Clean pure sine reference tone for Backplate Tuner (stops immediately on release/stopAll). */
    fun startReferenceTone(hz: Float) {
        stopReferenceTone()
        if (isMuted()) return
        refRunning = true
        refThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(2048)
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
                            .setSampleRate(SR)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull() ?: return@Thread
            activeRefTrack.set(track)
            val buf = ShortArray(512)
            var phase = 0.0
            var total = 0L
            try {
                track.play()
                while (refRunning && !isMuted()) {
                    for (i in buf.indices) {
                        val env = if (total < 320) total / 320.0 else 1.0
                        phase += hz.toDouble() / SR
                        phase -= floor(phase)
                        buf[i] = (sin(2.0 * PI * phase) * 0.36 * env * Short.MAX_VALUE).toInt().toShort()
                        total++
                    }
                    track.write(buf, 0, buf.size)
                }
            } finally {
                activeRefTrack.set(null)
                runCatching { track.stop(); track.release() }
            }
        }, "glyph4a-ref-tone").apply { isDaemon = true; start() }
    }

    fun stopReferenceTone() {
        refRunning = false
        runCatching { activeRefTrack.get()?.stop() }
        refThread?.let { runCatching { it.join(100) } }
        refThread = null
    }

    private fun playOneShot(pcm: ShortArray) {
        val bytes = pcm.size * 2
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SR)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(bytes.coerceAtLeast(1024))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: return

        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            val waitMs = ((pcm.size.toLong() * 1000L) / SR + 40L).coerceAtMost(900L)
            Thread.sleep(waitMs)
        } catch (_: Throwable) {
        } finally {
            runCatching { track.stop(); track.release() }
        }
    }
}
