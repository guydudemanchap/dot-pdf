package app.dottools.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** In-place radix-2 FFT for a fixed power-of-two size. */
class Fft(val n: Int) {
    init {
        require(n >= 2 && n and (n - 1) == 0) { "FFT size must be a power of two, got $n" }
    }

    private val bits = Integer.numberOfTrailingZeros(n)
    private val cosT = DoubleArray(n / 2) { cos(2.0 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { sin(2.0 * PI * it / n) }
    private val rev = IntArray(n) { Integer.reverse(it) ushr (32 - bits) }

    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean = false) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var start = 0
            while (start < n) {
                var k = 0
                for (j in start until start + half) {
                    val c = cosT[k]
                    val s = if (inverse) sinT[k] else -sinT[k]
                    val l = j + half
                    val tre = re[l] * c - im[l] * s
                    val tim = re[l] * s + im[l] * c
                    re[l] = re[j] - tre
                    im[l] = im[j] - tim
                    re[j] += tre
                    im[j] += tim
                    k += step
                }
                start += size
            }
            size *= 2
        }
        if (inverse) {
            for (i in 0 until n) {
                re[i] /= n
                im[i] /= n
            }
        }
    }
}

data class PitchResult(val frequency: Double, val confidence: Double, val rms: Double)

/**
 * YIN pitch detection (de Cheveigné and Kawahara, 2002), with the difference function computed
 * through the FFT so a 4096-sample frame costs a few hundred microseconds.
 *
 * Frames shorter than [frameSize] are rejected. Quiet frames (below [minRms]) and frames with no
 * clear period return null rather than a guess.
 */
class PitchDetector(
    private val sampleRate: Int,
    val frameSize: Int = 4096,
    minFrequency: Double = 30.0,
    maxFrequency: Double = 1600.0,
    private val threshold: Double = 0.12,
    private val minRms: Double = 0.0025,
) {
    private val tauMax = minOf((sampleRate / minFrequency).toInt(), frameSize / 2)
    private val tauMin = maxOf(2, (sampleRate / maxFrequency).toInt())
    private val window = frameSize - tauMax
    private val fft = Fft(frameSize)
    private val aRe = DoubleArray(frameSize)
    private val aIm = DoubleArray(frameSize)
    private val xRe = DoubleArray(frameSize)
    private val xIm = DoubleArray(frameSize)
    private val prefix = DoubleArray(frameSize + 1)
    private val diff = DoubleArray(tauMax + 2)
    private val cmnd = DoubleArray(tauMax + 2)

    init {
        require(frameSize and (frameSize - 1) == 0) { "frameSize must be a power of two" }
        require(window > tauMax / 2) { "frame too short for the lowest frequency" }
    }

    fun detect(frame: FloatArray): PitchResult? {
        if (frame.size < frameSize) return null
        // Remove DC so a microphone offset can't masquerade as a low note.
        var mean = 0.0
        for (i in 0 until frameSize) mean += frame[i]
        mean /= frameSize
        var energy = 0.0
        for (i in 0 until frameSize) {
            val v = frame[i] - mean
            xRe[i] = v
            xIm[i] = 0.0
            aRe[i] = if (i < window) v else 0.0
            aIm[i] = 0.0
            energy += v * v
        }
        val rms = sqrt(energy / frameSize)
        if (rms < minRms) return null

        prefix[0] = 0.0
        for (i in 0 until frameSize) prefix[i + 1] = prefix[i] + xRe[i] * xRe[i]

        // r(τ) = Σ a[j]·x[j+τ] via conj(FFT(a))·FFT(x). No wrap-around: j+τ < frameSize for every term.
        fft.transform(aRe, aIm)
        fft.transform(xRe, xIm)
        for (i in 0 until frameSize) {
            val re = aRe[i] * xRe[i] + aIm[i] * xIm[i]
            val im = aRe[i] * xIm[i] - aIm[i] * xRe[i]
            aRe[i] = re
            aIm[i] = im
        }
        fft.transform(aRe, aIm, inverse = true)

        val e0 = prefix[window]
        for (tau in 0..tauMax) {
            val et = prefix[tau + window] - prefix[tau]
            diff[tau] = maxOf(0.0, e0 + et - 2.0 * aRe[tau])
        }
        // Cumulative mean normalised difference.
        cmnd[0] = 1.0
        var running = 0.0
        for (tau in 1..tauMax) {
            running += diff[tau]
            cmnd[tau] = if (running > 0.0) diff[tau] * tau / running else 1.0
        }

        var best = -1
        var tau = tauMin
        while (tau < tauMax) {
            if (cmnd[tau] < threshold) {
                while (tau + 1 < tauMax && cmnd[tau + 1] < cmnd[tau]) tau++
                best = tau
                break
            }
            tau++
        }
        if (best < 0) {
            // No dip under the threshold: accept the deepest one only if it's still convincing.
            var minVal = Double.MAX_VALUE
            for (t in tauMin until tauMax) {
                if (cmnd[t] < minVal) {
                    minVal = cmnd[t]
                    best = t
                }
            }
            if (best < 0 || minVal > 0.22) return null
        }
        if (best <= tauMin || best >= tauMax - 1) return null

        // Parabolic interpolation on the raw difference for sub-sample precision.
        val s0 = diff[best - 1]
        val s1 = diff[best]
        val s2 = diff[best + 1]
        val denom = s0 + s2 - 2.0 * s1
        val shift = if (abs(denom) > 1e-12) (0.5 * (s0 - s2) / denom).coerceIn(-1.0, 1.0) else 0.0
        val period = best + shift
        if (period <= 0.0) return null
        return PitchResult(sampleRate / period, (1.0 - cmnd[best]).coerceIn(0.0, 1.0), rms)
    }
}

/** Steadies a stream of pitch readings: a short median rejects single wrong frames and octave slips. */
class PitchSmoother(private val size: Int = 5, private val holdFrames: Int = 12) {
    private val recent = ArrayDeque<Double>()
    private var silent = 0
    private var last: Double? = null

    fun push(frequency: Double?): Double? {
        if (frequency == null || frequency <= 0.0 || frequency.isNaN()) {
            silent++
            if (silent > holdFrames) {
                recent.clear()
                last = null
            }
            return last
        }
        silent = 0
        val cents = 1200.0 * ln(frequency / 440.0) / LN2
        recent.addLast(cents)
        while (recent.size > size) recent.removeFirst()
        val sorted = recent.sorted()
        val median = sorted[sorted.size / 2]
        val out = 440.0 * Math.pow(2.0, median / 1200.0)
        last = out
        return out
    }

    fun reset() {
        recent.clear()
        silent = 0
        last = null
    }
}

private val LN2 = ln(2.0)

data class Note(val name: String, val octave: Int, val midi: Int, val cents: Double, val target: Double)

enum class Instrument(val title: String, val short: String, val strings: List<Int>) {
    CHROMATIC("Chromatic", "Chr", emptyList()),
    GUITAR("Guitar", "Gtr", listOf(40, 45, 50, 55, 59, 64)),
    BASS("Bass", "Bass", listOf(28, 33, 38, 43)),
    UKULELE("Ukulele", "Uke", listOf(67, 60, 64, 69)),
}

object Notes {
    private val names = arrayOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")

    fun midiOf(frequency: Double, a4: Double): Double = 69.0 + 12.0 * ln(frequency / a4) / LN2

    fun frequencyOf(midi: Int, a4: Double): Double = a4 * Math.pow(2.0, (midi - 69) / 12.0)

    fun name(midi: Int): String = names[((midi % 12) + 12) % 12]

    fun octave(midi: Int): Int = floor(midi / 12.0).toInt() - 1

    /** The nearest note and how far off it is, in cents (−50…+50). */
    fun nearest(frequency: Double, a4: Double): Note {
        val m = midiOf(frequency, a4)
        val n = m.roundToInt()
        return Note(name(n), octave(n), n, (m - n) * 100.0, frequencyOf(n, a4))
    }

    /** For an instrument: the string closest to what's playing, and how far off it is (may exceed ±50). */
    fun nearestString(frequency: Double, a4: Double, strings: List<Int>): Note? {
        if (strings.isEmpty()) return null
        val m = midiOf(frequency, a4)
        val s = strings.minBy { abs(m - it) }
        return Note(name(s), octave(s), s, (m - s) * 100.0, frequencyOf(s, a4))
    }
}
