package app.glyph4a.core

import app.glyph4a.data.ChargeScaleMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared 6-zone × 6-level (`L ∈ {0..5}^6`, 46,656 discrete states) + 12-bit (`0..4000`)
 * mathematical engine for Nothing Phone (4a) (`DEVICE_25111`, indices `0 = A1` top .. `5 = A6` bottom).
 */
object GlyphMath {
    const val ZONES = 6
    const val MAX_LEVEL = 5
    const val MAX_HW_LIGHT = 4000
    const val TOTAL_STATES = 46_656 // 6^6

    /** Perceptually gamma-calibrated 12-bit hardware luminance LUT (0..4000). */
    val LEVEL_TO_HW_LIGHT = intArrayOf(0, 280, 760, 1500, 2600, 4000)

    fun zero(): IntArray = IntArray(ZONES)

    fun full(level: Int = MAX_LEVEL): IntArray {
        val v = level.coerceIn(0, MAX_LEVEL)
        return IntArray(ZONES) { v }
    }

    fun clampLevels(raw: IntArray): IntArray =
        IntArray(ZONES) { i -> (raw.getOrNull(i) ?: 0).coerceIn(0, MAX_LEVEL) }

    fun levelsToHw(levels: IntArray, maxHwCap: Int = MAX_HW_LIGHT): IntArray {
        val cap = maxHwCap.coerceIn(0, MAX_HW_LIGHT)
        val scale = cap / MAX_HW_LIGHT.toFloat()
        return IntArray(ZONES) { i ->
            val lv = (levels.getOrNull(i) ?: 0).coerceIn(0, MAX_LEVEL)
            if (lv == 0) 0 else (LEVEL_TO_HW_LIGHT[lv] * scale).roundToInt().coerceIn(if (cap > 0) 80 else 0, cap)
        }
    }

    fun hwToLevels(hw: IntArray): IntArray = IntArray(ZONES) { i ->
        val v = (hw.getOrNull(i) ?: 0).coerceIn(0, MAX_HW_LIGHT)
        when {
            v <= 40 -> 0
            v < 520 -> 1
            v < 1130 -> 2
            v < 2050 -> 3
            v < 3300 -> 4
            else -> 5
        }
    }

    /** 15 ms crisp snap attack interpolation in native 12-bit hardware space (0..4000). */
    fun snapAttack12Bit(startHw: Int, targetHw: Int, dtMs: Long, attackMs: Float = 15f): Int {
        if (targetHw <= startHw || attackMs <= 1f || dtMs >= attackMs) return targetHw.coerceIn(0, MAX_HW_LIGHT)
        val u = (dtMs / attackMs).coerceIn(0f, 1f)
        // Fast ease-out quadratic snap
        val eased = 1f - (1f - u) * (1f - u)
        return (startHw + (targetHw - startHw) * eased).roundToInt().coerceIn(0, MAX_HW_LIGHT)
    }

    /**
     * Exponential phosphor melt decay in native 12-bit hardware space (`4000 → 1800 → 700 → 220 → 0`).
     */
    fun phosphorMelt12Bit(startHw: Int, targetHw: Int, dtMs: Long, tauMs: Float = 82f): Int {
        if (startHw <= targetHw || dtMs <= 0L) return startHw.coerceIn(0, MAX_HW_LIGHT)
        val decay = exp((-dtMs.toDouble() / tauMs.coerceAtLeast(10f)))
        val v = targetHw + (startHw - targetHw) * decay
        return if (v - targetHw < 35.0) targetHw.coerceIn(0, MAX_HW_LIGHT) else v.roundToInt().coerceIn(0, MAX_HW_LIGHT)
    }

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
     */
    fun linear30(pct: Float, topDown: Boolean = false): IntArray {
        val s = ((pct.coerceIn(0f, 100f) / 100f) * 30f).roundToInt().coerceIn(0, 30)
        return linear30Steps(s, topDown)
    }

    /**
     * Clamped `0–100%` Charge Meter Scale:
     * - `0%` → all off (`S = 0`)
     * - `1%`..`99%` → clamped to `1..29` so `1%` always lights `A6 = L1` and ONLY `100%` locks `A1 = L5` (`S = 30`).
     */
    fun linear30Clamped(pct: Float, topDown: Boolean = false): IntArray {
        val p = pct.coerceIn(0f, 100f)
        val s = when {
            p <= 0f -> 0
            p >= 100f -> 30
            else -> ((p / 100f) * 30f).roundToInt().coerceIn(1, 29)
        }
        return linear30Steps(s, topDown)
    }

    /**
     * Exact `0% → Ceiling` Charge Scale:
     * Maps `[0, ceilingPct]` linearly across all 30 stages (e.g., at `90%` ceiling: `15%/bar`, `3%/stage`).
     */
    fun linear30Ceiling(pct: Float, ceilingPct: Int, topDown: Boolean = false): IntArray {
        val ceil = ceilingPct.coerceIn(10, 100).toFloat()
        val p = pct.coerceIn(0f, ceil)
        val s = when {
            p <= 0f -> 0
            p >= ceil -> 30
            else -> ((p / ceil) * 30f).roundToInt().coerceIn(1, 29)
        }
        return linear30Steps(s, topDown)
    }

    fun chargeScaledLevels(pct: Float, ceilingPct: Int, mode: ChargeScaleMode, topDown: Boolean = false): IntArray =
        when (mode) {
            ChargeScaleMode.FULL_100 -> linear30Clamped(pct, topDown)
            ChargeScaleMode.CEILING_EXACT -> linear30Ceiling(pct, ceilingPct, topDown)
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
     * Primitive 4 — Phosphor Exponential Decay (`0..5`):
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
     * - Lower half `A4–A6` (15 steps): Live outgoing watts (`0..7.5 W`) flowing downward toward USB-C.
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

        if (outgoingWatts > 0.25f) {
            val cadenceHz = (0.85f + (outgoingWatts / 7.5f) * 1.85f).coerceIn(0.85f, 2.7f)
            val pos = (timeSec * cadenceHz) % 1f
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

    fun shimmer(timeSec: Float, offset: Float, minL: Int, maxL: Int): Int {
        val w = (0.5 + 0.5 * sin(2.0 * PI * (timeSec + offset))).toFloat()
        return (minL + (maxL - minL) * w).roundToInt().coerceIn(0, MAX_LEVEL)
    }
}
