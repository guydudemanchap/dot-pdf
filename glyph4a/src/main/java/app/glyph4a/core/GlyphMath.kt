package app.glyph4a.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared 6-zone × 6-level (`L ∈ {0..5}^6`, 46,656 discrete states) mathematical engine for
 * Nothing Phone (4a) (`DEVICE_25111`, indices `0 = A1` top .. `5 = A6` bottom).
 */
object GlyphMath {
    const val ZONES = 6
    const val MAX_LEVEL = 5
    const val TOTAL_STATES = 46_656 // 6^6

    fun zero(): IntArray = IntArray(ZONES)

    fun full(level: Int = MAX_LEVEL): IntArray {
        val v = level.coerceIn(0, MAX_LEVEL)
        return IntArray(ZONES) { v }
    }

    fun clampLevels(raw: IntArray): IntArray =
        IntArray(ZONES) { i -> (raw.getOrNull(i) ?: 0).coerceIn(0, MAX_LEVEL) }

    /** Unique base-6 state identifier in [0, 46655]. */
    fun stateCode(levels: IntArray): Int {
        var code = 0
        for (i in 0 until ZONES) {
            code = code * 6 + (levels.getOrNull(i) ?: 0).coerceIn(0, MAX_LEVEL)
        }
        return code
    }

    /** Format `L[a1,a2,a3,a4,a5,a6]` for tabular monospace telemetry. */
    fun formatVector(levels: IntArray): String = buildString(18) {
        append("L[")
        for (i in 0 until ZONES) {
            if (i > 0) append(',')
            append((levels.getOrNull(i) ?: 0).coerceIn(0, MAX_LEVEL))
        }
        append(']')
    }

    /**
     * Primitive 1 — 30-Step Linear (`3.33%/step`):
     * `S = round(pct / 100 * 30)`
     * Bottom-up (`topDown = false`): `L[5 - k] = clamp(S - 5 * k, 0, 5)` for `k in 0..5`.
     * Top-down (`topDown = true`):   `L[k]     = clamp(S - 5 * k, 0, 5)` for `k in 0..5`.
     */
    fun linear30(pct: Float, topDown: Boolean = false): IntArray {
        val s = ((pct.coerceIn(0f, 100f) / 100f) * 30f).roundToInt().coerceIn(0, 30)
        return linear30Steps(s, topDown)
    }

    fun linear30Steps(steps: Int, topDown: Boolean = false): IntArray {
        val s = steps.coerceIn(0, 30)
        val out = IntArray(ZONES)
        for (k in 0 until ZONES) {
            val v = (s - 5 * k).coerceIn(0, MAX_LEVEL)
            if (topDown) out[k] = v else out[5 - k] = v
        }
        return out
    }

    /** Exact Android media volume mapping: 15 steps -> 2 brightness levels per click (0..30). */
    fun volumeSteps(step: Int, maxStep: Int = 15): IntArray {
        if (maxStep <= 0) return zero()
        val clamped = step.coerceIn(0, maxStep)
        val s = if (maxStep == 15) clamped * 2 else ((clamped.toFloat() / maxStep) * 30f).roundToInt()
        return linear30Steps(s, topDown = false)
    }

    data class BipolarResult(
        val levels: IntArray,
        val locked: Boolean,
        val signedSteps: Int,
    ) {
        override fun equals(other: Any?): Boolean =
            other is BipolarResult && levels.contentEquals(other.levels) && locked == other.locked && signedSteps == other.signedSteps

        override fun hashCode(): Int = 31 * (31 * levels.contentHashCode() + locked.hashCode()) + signedSteps
    }

    /**
     * Primitive 2 — Bipolar Signed Meter (`-15..+15`):
     * - Within `±deadband`: locks `A3 + A4` (indices 2 & 3) at solid `L5` (`locked = true`).
     * - Positive (`value > deadband`): climbs `A3 -> A1` (indices 2, 1, 0).
     * - Negative (`value < -deadband`): descends `A4 -> A6` (indices 3, 4, 5).
     */
    fun bipolar(value: Float, maxAbs: Float, deadband: Float): BipolarResult {
        if (abs(value) <= deadband) {
            return BipolarResult(intArrayOf(0, 0, MAX_LEVEL, MAX_LEVEL, 0, 0), locked = true, signedSteps = 0)
        }
        val span = maxAbs.coerceAtLeast(deadband + 1e-4f)
        val norm = ((abs(value) - deadband) / (span - deadband)).coerceIn(0f, 1f)
        val mag = (norm * 15f).roundToInt().coerceIn(1, 15)
        val out = IntArray(ZONES)
        if (value > 0f) {
            for (k in 0..2) out[2 - k] = (mag - 5 * k).coerceIn(0, MAX_LEVEL)
            return BipolarResult(out, locked = false, signedSteps = mag)
        } else {
            for (k in 0..2) out[3 + k] = (mag - 5 * k).coerceIn(0, MAX_LEVEL)
            return BipolarResult(out, locked = false, signedSteps = -mag)
        }
    }

    /**
     * Primitive 3 — Split-Bar Dual Channel:
     * `A1–A3` (15 steps) + `A4–A6` (15 steps) independent gauges.
     * By default both halves climb bottom-up within their 3-bar zone (`A3→A1` and `A6→A4`);
     * set [bottomDownward] = true for downward flow (`A4→A6`, e.g., Reverse Share 7.5 W to USB-C).
     */
    fun splitDual(
        topPct: Float,
        bottomPct: Float,
        bottomDownward: Boolean = false,
    ): IntArray {
        val topSteps = ((topPct.coerceIn(0f, 100f) / 100f) * 15f).roundToInt().coerceIn(0, 15)
        val botSteps = ((bottomPct.coerceIn(0f, 100f) / 100f) * 15f).roundToInt().coerceIn(0, 15)
        val out = IntArray(ZONES)
        for (k in 0..2) {
            out[2 - k] = (topSteps - 5 * k).coerceIn(0, MAX_LEVEL)
            val bv = (botSteps - 5 * k).coerceIn(0, MAX_LEVEL)
            if (bottomDownward) out[3 + k] = bv else out[5 - k] = bv
        }
        return out
    }

    /**
     * Primitive 4 — Phosphor Exponential Decay:
     * `L_i(t) = round(peak * exp(-alpha * dt))` clamped to `0..5`.
     */
    fun phosphorDecay(dtSec: Float, alpha: Float = 3.2f, peak: Int = MAX_LEVEL): Int {
        if (dtSec <= 0f) return peak.coerceIn(0, MAX_LEVEL)
        val p = peak.coerceIn(0, MAX_LEVEL)
        return (p * exp((-alpha.coerceAtLeast(0.05f) * dtSec).toDouble())).roundToInt().coerceIn(0, MAX_LEVEL)
    }

    /** Center outward fill (`A3+A4` -> `A2+A5` -> `A1+A6`, 15 symmetric steps). */
    fun centerOutward(pct: Float): IntArray {
        val s = ((pct.coerceIn(0f, 100f) / 100f) * 15f).roundToInt().coerceIn(0, 15)
        val out = IntArray(ZONES)
        for (ring in 0..2) {
            val v = (s - 5 * ring).coerceIn(0, MAX_LEVEL)
            out[2 - ring] = v
            out[3 + ring] = v
        }
        return out
    }

    /** Outer pincer (`A1+A6` -> `A2+A5` -> `A3+A4`, 15 symmetric steps). */
    fun outerPincer(pct: Float): IntArray {
        val s = ((pct.coerceIn(0f, 100f) / 100f) * 15f).roundToInt().coerceIn(0, 15)
        val out = IntArray(ZONES)
        for (ring in 0..2) {
            val v = (s - 5 * ring).coerceIn(0, MAX_LEVEL)
            out[ring] = v
            out[5 - ring] = v
        }
        return out
    }

    /** Organic sinusoidal breath curve `0..5` across phase `[0, 1]`. */
    fun breathLevel(phase01: Float, minLevel: Int = 1, maxLevel: Int = MAX_LEVEL): Int {
        val s = (0.5 - 0.5 * kotlin.math.cos(2.0 * PI * phase01.coerceIn(0f, 1f))).toFloat()
        return (minLevel + (maxLevel - minLevel) * s).roundToInt().coerceIn(0, MAX_LEVEL)
    }

    /**
     * Autonomous Innovation Tool Math — Reverse Share (7.5 W OTG Power-Share):
     * - Upper half `A1–A3` (15 steps): Donor battery reserve above [floorPct].
     * - Lower half `A4–A6` (15 steps): Live outgoing watts (`0..7.5 W`) flowing downward toward
     *   the USB-C port (`A4 -> A5 -> A6`), overlaid with a phosphor transfer pulse scaled by watts.
     */
    fun reverseShareFrame(
        batteryPct: Int,
        floorPct: Int,
        outgoingWatts: Float,
        timeSec: Float,
    ): IntArray {
        val reserveSpan = (100 - floorPct).coerceAtLeast(5)
        val reservePct = (((batteryPct - floorPct).toFloat() / reserveSpan) * 100f).coerceIn(0f, 100f)
        val wattPct = ((outgoingWatts / 7.5f) * 100f).coerceIn(0f, 100f)
        val out = splitDual(topPct = reservePct, bottomPct = wattPct, bottomDownward = true)

        // Superimpose downward phosphor transfer comet across A4 -> A5 -> A6 while sharing power
        if (outgoingWatts > 0.25f) {
            val cadenceHz = (0.85f + (outgoingWatts / 7.5f) * 1.85f).coerceIn(0.85f, 2.7f)
            val pos = (timeSec * cadenceHz) % 1f // 0..1 downward across indices 3, 4, 5
            val head = 3f + pos * 2.6f
            for (idx in 3..5) {
                val lag = head - idx
                if (lag >= 0f && lag < 1.6f) {
                    val pulse = phosphorDecay(lag * 0.45f, alpha = 2.6f, peak = MAX_LEVEL)
                    out[idx] = maxOf(out[idx], pulse)
                }
            }
        }
        return out
    }

    /** Smooth sine shimmer helper for organic patterns. */
    fun shimmer(timeSec: Float, offset: Float, minL: Int, maxL: Int): Int {
        val w = (0.5 + 0.5 * sin(2.0 * PI * (timeSec + offset))).toFloat()
        return (minL + (maxL - minL) * w).roundToInt().coerceIn(0, MAX_LEVEL)
    }
}
