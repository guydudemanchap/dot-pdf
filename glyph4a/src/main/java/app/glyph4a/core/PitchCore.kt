package app.glyph4a.core

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class PitchReading(
    val hz: Float,
    val note: String,
    val octave: Int,
    val cents: Float,
)

enum class GuitarString(val label: String, val hz: Float) {
    E2("E2", 82.41f),
    A2("A2", 110.00f),
    D3("D3", 146.83f),
    G3("G3", 196.00f),
    B3("B3", 246.94f),
    E4("E4", 329.63f),
}

/**
 * Lightweight YIN-style normalized difference pitch detector for Backplate Tuner (65 Hz .. 1100 Hz).
 */
object PitchCore {
    private val NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun detect(pcm: ShortArray, sampleRate: Int = 44_100): PitchReading? {
        val n = pcm.size
        if (n < 1024) return null

        var rmsSum = 0.0
        val x = DoubleArray(n) { i ->
            val v = pcm[i] / 32768.0
            rmsSum += v * v
            v
        }
        val rms = sqrt(rmsSum / n)
        if (rms < 0.012) return null

        val minLag = (sampleRate / 1100).coerceAtLeast(24)
        val maxLag = (sampleRate / 65).coerceAtMost(n / 2 - 2)
        val diff = DoubleArray(maxLag + 1)
        val cmnd = DoubleArray(maxLag + 1)
        cmnd[0] = 1.0
        var runningSum = 0.0

        val window = n / 2
        for (tau in 1..maxLag) {
            var d = 0.0
            for (i in 0 until window) {
                val delta = x[i] - x[i + tau]
                d += delta * delta
            }
            diff[tau] = d
            runningSum += d
            cmnd[tau] = if (runningSum > 1e-12) d * tau / runningSum else 1.0
        }

        var bestTau = -1
        for (tau in minLag until maxLag) {
            if (cmnd[tau] < 0.18 && cmnd[tau] <= cmnd[tau - 1] && cmnd[tau] <= cmnd[tau + 1]) {
                bestTau = tau
                break
            }
        }
        if (bestTau < 0) return null

        // Parabolic refinement
        val s0 = cmnd[bestTau - 1]
        val s1 = cmnd[bestTau]
        val s2 = cmnd[bestTau + 1]
        val denom = 2.0 * s1 - s2 - s0
        val refinedTau = if (kotlin.math.abs(denom) > 1e-9) bestTau + (s2 - s0) / (2.0 * denom) else bestTau.toDouble()
        val hz = (sampleRate / refinedTau).toFloat()
        return nearestNote(hz)
    }

    fun nearestNote(hz: Float, a4Hz: Float = 440f): PitchReading {
        val midi = 69.0 + 12.0 * ln(hz.toDouble() / a4Hz) / ln(2.0)
        val nearest = midi.roundToInt()
        val cents = ((midi - nearest) * 100.0).toFloat()
        val idx = ((nearest % 12) + 12) % 12
        val octave = nearest / 12 - 1
        return PitchReading(hz = hz, note = NAMES[idx], octave = octave, cents = cents)
    }

    fun centsAgainst(hz: Float, targetHz: Float): Float =
        (1200.0 * ln(hz.toDouble() / targetHz) / ln(2.0)).toFloat()

    fun referenceFrequency(noteIndex: Int, octave: Int, a4Hz: Float = 440f): Float {
        val midi = (octave + 1) * 12 + noteIndex
        return (a4Hz * 2.0.pow((midi - 69) / 12.0)).toFloat()
    }
}
