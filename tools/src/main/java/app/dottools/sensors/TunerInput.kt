package app.dottools.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.dottools.core.PitchDetector
import app.dottools.core.PitchSmoother
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.log10
import kotlin.math.max

/** What the tuner hears: a steady frequency (or none) and a rough loudness, 0–1. */
data class Heard(val frequency: Double?, val level: Float)

/** Why the tuner can't listen, if it can't. */
enum class MicTrouble { NONE, UNAVAILABLE }

/**
 * Listens to the microphone and reports pitch about 43 times a second. Uses the
 * voice-recognition input, which Android keeps free of noise suppression and auto gain,
 * so the waveform the detector sees is the instrument, not a processed version of it.
 */
@SuppressLint("MissingPermission")
@Composable
fun rememberPitch(active: Boolean): Pair<State<Heard>, State<MicTrouble>> {
    val granted = rememberGranted(Manifest.permission.RECORD_AUDIO)
    val heard = remember { mutableStateOf(Heard(null, 0f)) }
    val trouble = remember { mutableStateOf(MicTrouble.NONE) }
    LaunchedEffect(active, granted) {
        heard.value = Heard(null, 0f)
        if (!active || !granted) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val rate = 44_100
            val detector = PitchDetector(rate)
            val smoother = PitchSmoother()
            val frame = FloatArray(detector.frameSize)
            val hop = 1024
            val chunk = ShortArray(hop)
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) {
                withContext(Dispatchers.Main) { trouble.value = MicTrouble.UNAVAILABLE }
                return@withContext
            }
            val rec = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, max(min, detector.frameSize * 4),
                )
            } catch (_: Exception) {
                null
            }
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                rec?.release()
                withContext(Dispatchers.Main) { trouble.value = MicTrouble.UNAVAILABLE }
                return@withContext
            }
            withContext(Dispatchers.Main) { trouble.value = MicTrouble.NONE }
            try {
                rec.startRecording()
                var filled = 0
                while (isActive) {
                    var got = 0
                    while (got < hop && isActive) {
                        val n = rec.read(chunk, got, hop - got)
                        if (n < 0) throw IllegalStateException("read $n")
                        got += n
                    }
                    System.arraycopy(frame, hop, frame, 0, frame.size - hop)
                    val base = frame.size - hop
                    for (i in 0 until hop) frame[base + i] = chunk[i] / 32_768f
                    filled = minOf(frame.size, filled + hop)
                    if (filled < frame.size) continue
                    val r = detector.detect(frame)
                    val f = smoother.push(r?.frequency)
                    var acc = 0.0
                    for (i in base until frame.size) acc += frame[i] * frame[i]
                    val rms = kotlin.math.sqrt(acc / hop)
                    // −60 dBFS → 0, −10 dBFS → 1.
                    val level = ((20 * log10(rms.coerceAtLeast(1e-6)) + 60) / 50).toFloat().coerceIn(0f, 1f)
                    withContext(Dispatchers.Main) { heard.value = Heard(f, level) }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) { trouble.value = MicTrouble.UNAVAILABLE }
            } finally {
                try {
                    rec.stop()
                } catch (_: Exception) {
                }
                rec.release()
            }
        }
    }
    return heard to trouble
}
