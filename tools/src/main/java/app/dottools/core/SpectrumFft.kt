package app.dottools.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class SpectrumFrame(
    val bands: FloatArray,
    val peakHz: Float,
    val peakNote: String,
    val peakDb: Float,
)

/**
 * Pure Kotlin 2048-point Hann-windowed in-place Radix-2 FFT + 32 logarithmic band analyzer.
 */
object SpectrumFft {
    const val SIZE = 2048
    const val BANDS = 32
    private const val MIN_HZ = 40.0
    private const val MAX_HZ = 16_000.0

    private val hann = DoubleArray(SIZE) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i / (SIZE - 1)))
    }

    private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    /** In-place Cooley-Tukey Radix-2 FFT. [re] and [im] must have power-of-two length. */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(n == im.size && (n and (n - 1)) == 0) { "FFT size must be power of two" }

        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang)
            val wLenIm = sin(ang)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** Compute 32 log-spaced bands (0..1) and dominant frequency + musical note from PCM shorts. */
    fun analyze(pcm: ShortArray, sampleRate: Int = 44_100, a4Hz: Float = 440f): SpectrumFrame {
        val re = DoubleArray(SIZE)
        val im = DoubleArray(SIZE)
        val count = minOf(pcm.size, SIZE)
        for (i in 0 until count) {
            re[i] = (pcm[i] / 32768.0) * hann[i]
        }
        fft(re, im)

        val half = SIZE / 2
        val mags = DoubleArray(half)
        val binHz = sampleRate.toDouble() / SIZE
        var peakBin = 1
        var peakMag = 0.0
        val minPeakBin = (40.0 / binHz).toInt().coerceAtLeast(1)
        val maxPeakBin = (12_000.0 / binHz).toInt().coerceAtMost(half - 1)

        for (b in 1 until half) {
            val m = sqrt(re[b] * re[b] + im[b] * im[b]) / (SIZE * 0.25)
            mags[b] = m
            if (b in minPeakBin..maxPeakBin && m > peakMag) {
                peakMag = m
                peakBin = b
            }
        }

        // Parabolic peak interpolation for sub-bin accuracy
        val refinedBin = if (peakBin in 1 until (half - 1) && peakMag > 1e-6) {
            val a = mags[peakBin - 1]
            val b = mags[peakBin]
            val c = mags[peakBin + 1]
            val denom = a - 2.0 * b + c
            val delta = if (kotlin.math.abs(denom) > 1e-12) (0.5 * (a - c) / denom).coerceIn(-0.5, 0.5) else 0.0
            peakBin + delta
        } else {
            peakBin.toDouble()
        }

        val peakDb = (20.0 * log10(peakMag.coerceAtLeast(1e-6))).toFloat()
        val peakHz = if (peakDb > -65f) (refinedBin * binHz).toFloat() else 0f
        val peakNote = if (peakHz > 25f) hzToNote(peakHz, a4Hz) else "—"

        val bands = FloatArray(BANDS)
        val logMin = ln(MIN_HZ)
        val logMax = ln(minOf(MAX_HZ, sampleRate * 0.48))
        for (k in 0 until BANDS) {
            val f0 = kotlin.math.exp(logMin + (logMax - logMin) * k / BANDS)
            val f1 = kotlin.math.exp(logMin + (logMax - logMin) * (k + 1) / BANDS)
            val b0 = (f0 / binHz).toInt().coerceIn(1, half - 1)
            val b1 = (f1 / binHz).toInt().coerceIn(b0, half - 1)
            var sum = 0.0
            for (b in b0..b1) sum += mags[b]
            val avg = sum / (b1 - b0 + 1)
            val db = 20.0 * log10(avg.coerceAtLeast(1e-6))
            bands[k] = ((db + 68.0) / 62.0).toFloat().coerceIn(0f, 1f)
        }
        return SpectrumFrame(bands = bands, peakHz = peakHz, peakNote = peakNote, peakDb = peakDb)
    }

    fun hzToNote(hz: Float, a4Hz: Float = 440f): String {
        if (hz <= 0f) return "—"
        val midi = (69.0 + 12.0 * (ln(hz.toDouble() / a4Hz.toDouble()) / ln(2.0))).roundToInt()
        val idx = ((midi % 12) + 12) % 12
        val octave = (midi / 12) - 1
        return "${NOTE_NAMES[idx]}$octave"
    }

    /** Utility for tests and calibration: generate pure sine PCM. */
    fun sinePcm(freqHz: Double, sampleRate: Int = 44_100, size: Int = SIZE, amp: Double = 0.7): ShortArray =
        ShortArray(size) { i ->
            (sin(2.0 * PI * freqHz * i / sampleRate) * amp * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
}
