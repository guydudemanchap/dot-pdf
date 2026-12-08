package app.glyph4a.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** Single timed step in a deterministic Glyph Bar choreography. */
data class GlyphStep(
    val levels: IntArray,
    val durationMs: Long,
    val cue: Cue = Cue.NONE,
) {
    enum class Cue { NONE, FINALE_SOUND, LOW_TAP, HAPTIC_TICK, HAPTIC_CLICK }

    override fun equals(other: Any?): Boolean =
        other is GlyphStep && levels.contentEquals(other.levels) && durationMs == other.durationMs && cue == other.cue

    override fun hashCode(): Int = 31 * (31 * levels.contentHashCode() + durationMs.hashCode()) + cue.hashCode()
}

// ------------------------------------------------------------------ 10 Charge Fill Patterns

enum class ChargeFillPattern(val label: String) {
    SEQUENTIAL_CLIMB("Sequential Climb"),
    LINEAR_30("30-Step Linear"),
    SPLIT_BATT_WATTS("Split Batt + Watts"),
    PHOSPHOR_WAVE("Phosphor Wave"),
    BREATHING_CAP("Breathing Cap"),
    DROPLET_STACK("Droplet Stack"),
    CENTER_OUTWARD("Center Outward Fill"),
    LADDER_SPARK("Ladder Spark"),
    THERMAL_EQUILIBRIUM("Thermal Equilibrium"),
    MINIMAL_FRONTIER("Minimal Frontier Tip"),
}

// ------------------------------------------------------------------ 9 Ceiling Finale Patterns

enum class CeilingFinalePattern(val label: String) {
    ONE_TWO_THREE_FULL("1-2-3, 1-2-3 → Full Glow"),
    CENTER_BLOOM("Center Bloom → Full Glow"),
    DOUBLE_FLASH_HOLD("Double Flash → Hold"),
    RIPPLE_CASCADE("Ripple Cascade"),
    PENDULUM_LOCK("Pendulum Lock → Full"),
    THREE_TWO_ONE_DROP("3-2-1 Drop → Full Glow"),
    ZIPPER_MEET("Zipper Meet → Full"),
    HARMONIC_SHIMMER("Harmonic Shimmer"),
    HEARTBEAT_CROWN("Heartbeat Crown"),
}

enum class FinaleSound(val label: String) {
    WARM_CHORD("Warm Chord"),
    DUAL_CHIME("Dual Chime"),
    TACTILE_CLICK("Tactile Click"),
    SILENT("Silent"),
}

// ------------------------------------------------------------------ 9 Low Battery Patterns

enum class LowBatteryPattern(val label: String) {
    ONE_TWO_TAP("1-2, 1-2 → TAP"),
    DYING_EMBER("Dying Ember"),
    SLOW_HEARTBEAT("Slow Heartbeat"),
    SINKING_DROP("Sinking Drop"),
    TRIPLE_BLINK("Triple Blink"),
    VOLTAGE_SAG("Voltage Sag"),
    FLATLINE_COLLAPSE("Flatline Collapse"),
    LOW_SONAR_PING("Low Sonar Ping"),
    GHOST_BREATH("Ghost Breath"),
}

enum class LowBatterySound(val label: String) {
    SOFT_DOUBLE_TAP("Soft Double Tap"),
    WARM_LOW_PULSE("Warm Low Pulse"),
    SILENT("Silent"),
}

// ------------------------------------------------------------------ 8 Shake Peek Styles

enum class ShakePeekStyle(val label: String) {
    LINEAR_30("30-Step Bar"),
    QUICK_6_COUNT("Quick 6-Bar Count"),
    SPLIT_BATT_THERMAL("Split Batt + Thermal"),
    RISING_SWEEP("Rising Sweep Reveal"),
    CENTER_OUTWARD("Center Outward Gauge"),
    SINGLE_FRONTIER("Single Frontier Dot"),
    DOUBLE_TAP_FLASH("Double-Tap Flash"),
    TOP_DOWN_DRAIN("Top-Down Drain"),
}

// ------------------------------------------------------------------ 8 Sound & Room Mappings

enum class SoundMapping(val label: String) {
    BOTTOM_UP_PEAK("Bottom-Up Peak Hold"),
    SPLIT_LR_STEREO("Split L/R Stereo"),
    CENTER_OUTWARD("Center Outward"),
    INVERTED_WATERFALL("Inverted Waterfall"),
    BASS_MID_HIGH("Bass / Mid / High"),
    PHOSPHOR_COMET("Phosphor Comet"),
    OUTER_PINCER("Outer Pincer"),
    SINGLE_SPARK("Single Spark"),
}

/**
 * Pure-Kotlin deterministic frame & sequence generators for every Glyph (4a) expression library.
 */
object GlyphPatterns {

    /** Renders a live frame for any of the 10 Charge Fill Patterns (always silent). */
    fun chargeFillFrame(
        pattern: ChargeFillPattern,
        batteryPct: Float,
        watts: Float,
        tempC: Float,
        timeSec: Float,
    ): IntArray {
        val pct = batteryPct.coerceIn(0f, 100f)
        val base = GlyphMath.linear30(pct, topDown = false)
        val frontier = (5 - ((pct / 100f) * 5.99f).toInt().coerceIn(0, 5))
        return when (pattern) {
            ChargeFillPattern.SEQUENTIAL_CLIMB -> {
                val out = base.copyOf()
                val sweep = 5 - ((timeSec * 4.5f).toInt() % (6 - frontier).coerceAtLeast(1))
                if (sweep in 0..5) out[sweep] = maxOf(out[sweep], 5)
                out
            }
            ChargeFillPattern.LINEAR_30 -> base
            ChargeFillPattern.SPLIT_BATT_WATTS -> {
                val wattPct = (watts / 50f * 100f).coerceIn(0f, 100f)
                GlyphMath.splitDual(topPct = pct, bottomPct = wattPct)
            }
            ChargeFillPattern.PHOSPHOR_WAVE -> {
                val out = base.copyOf()
                val head = 5f - ((timeSec * 3.2f) % 6f)
                for (i in frontier..5) {
                    val d = abs(i - head)
                    val glow = GlyphMath.phosphorDecay(d * 0.4f, alpha = 2.4f, peak = 5)
                    out[i] = maxOf(out[i], glow)
                }
                out
            }
            ChargeFillPattern.BREATHING_CAP -> {
                val out = base.copyOf()
                out[frontier] = GlyphMath.breathLevel((timeSec * 0.65f) % 1f, minLevel = 1, maxLevel = 5)
                out
            }
            ChargeFillPattern.DROPLET_STACK -> {
                val out = base.copyOf()
                val dropIdx = ((timeSec * 5.0f).toInt() % (frontier + 1).coerceAtLeast(1))
                if (dropIdx < frontier) {
                    out[dropIdx] = 4
                    if (dropIdx > 0) out[dropIdx - 1] = maxOf(out[dropIdx - 1], 1)
                }
                out
            }
            ChargeFillPattern.CENTER_OUTWARD -> GlyphMath.centerOutward(pct)
            ChargeFillPattern.LADDER_SPARK -> {
                val out = base.copyOf()
                val spark = 5 - ((timeSec * 7.5f).toInt() % 6)
                out[spark] = if (spark >= frontier) 5 else 2
                out
            }
            ChargeFillPattern.THERMAL_EQUILIBRIUM -> {
                val thermalPct = ((tempC - 22f) / 26f * 100f).coerceIn(0f, 100f)
                GlyphMath.splitDual(topPct = pct, bottomPct = thermalPct)
            }
            ChargeFillPattern.MINIMAL_FRONTIER -> {
                IntArray(6) { i ->
                    when {
                        i == frontier -> GlyphMath.breathLevel((timeSec * 0.8f) % 1f, minLevel = 2, maxLevel = 5)
                        i > frontier -> 1
                        else -> 0
                    }
                }
            }
        }
    }

    /** Generates a finite, one-shot sequence for each of the 9 Charge Ceiling Finale patterns. */
    fun ceilingFinaleSequence(pattern: CeilingFinalePattern): List<GlyphStep> {
        fun fullFade(cue: GlyphStep.Cue = GlyphStep.Cue.FINALE_SOUND): List<GlyphStep> = listOf(
            GlyphStep(GlyphMath.full(5), 520, cue),
            GlyphStep(GlyphMath.full(4), 110),
            GlyphStep(GlyphMath.full(3), 110),
            GlyphStep(GlyphMath.full(2), 110),
            GlyphStep(GlyphMath.full(1), 120),
            GlyphStep(GlyphMath.zero(), 40),
        )

        return when (pattern) {
            CeilingFinalePattern.ONE_TWO_THREE_FULL -> {
                // Bottom 3 sweep twice (A6 -> A5 -> A4, A6 -> A5 -> A4), then blaze all 6 at L5 + sound + fade to off.
                val sweep = listOf(
                    GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 115, GlyphStep.Cue.HAPTIC_TICK),
                    GlyphStep(intArrayOf(0, 0, 0, 0, 5, 2), 115),
                    GlyphStep(intArrayOf(0, 0, 0, 5, 2, 1), 130),
                    GlyphStep(GlyphMath.zero(), 90),
                )
                sweep + sweep + fullFade()
            }
            CeilingFinalePattern.CENTER_BLOOM -> listOf(
                GlyphStep(intArrayOf(0, 0, 5, 5, 0, 0), 150, GlyphStep.Cue.HAPTIC_TICK),
                GlyphStep(intArrayOf(0, 5, 4, 4, 5, 0), 150),
                GlyphStep(intArrayOf(5, 4, 3, 3, 4, 5), 160),
                GlyphStep(GlyphMath.zero(), 80),
            ) + fullFade()
            CeilingFinalePattern.DOUBLE_FLASH_HOLD -> listOf(
                GlyphStep(GlyphMath.full(5), 130, GlyphStep.Cue.HAPTIC_TICK),
                GlyphStep(GlyphMath.zero(), 100),
                GlyphStep(GlyphMath.full(5), 130, GlyphStep.Cue.HAPTIC_TICK),
                GlyphStep(GlyphMath.zero(), 120),
            ) + fullFade()
            CeilingFinalePattern.RIPPLE_CASCADE -> {
                val up = (5 downTo 0).map { idx ->
                    GlyphStep(IntArray(6) { i -> if (i == idx) 5 else if (abs(i - idx) == 1) 2 else 0 }, 85)
                }
                val down = (1..5).map { idx ->
                    GlyphStep(IntArray(6) { i -> if (i == idx) 5 else if (abs(i - idx) == 1) 2 else 0 }, 75)
                }
                up + down + fullFade()
            }
            CeilingFinalePattern.PENDULUM_LOCK -> listOf(
                GlyphStep(intArrayOf(5, 2, 0, 0, 0, 0), 100),
                GlyphStep(intArrayOf(1, 5, 2, 0, 0, 0), 100),
                GlyphStep(intArrayOf(0, 1, 5, 2, 0, 0), 100),
                GlyphStep(intArrayOf(0, 0, 2, 5, 1, 0), 100),
                GlyphStep(intArrayOf(0, 0, 0, 2, 5, 1), 100),
                GlyphStep(intArrayOf(0, 0, 0, 0, 2, 5), 100),
                GlyphStep(intArrayOf(0, 0, 2, 5, 1, 0), 100),
                GlyphStep(intArrayOf(0, 0, 5, 5, 0, 0), 160, GlyphStep.Cue.HAPTIC_CLICK),
            ) + fullFade()
            CeilingFinalePattern.THREE_TWO_ONE_DROP -> {
                val drop = listOf(
                    GlyphStep(intArrayOf(5, 0, 0, 0, 0, 0), 110, GlyphStep.Cue.HAPTIC_TICK),
                    GlyphStep(intArrayOf(2, 5, 0, 0, 0, 0), 110),
                    GlyphStep(intArrayOf(1, 2, 5, 0, 0, 0), 120),
                    GlyphStep(GlyphMath.zero(), 85),
                )
                drop + drop + fullFade()
            }
            CeilingFinalePattern.ZIPPER_MEET -> listOf(
                GlyphStep(intArrayOf(5, 0, 0, 0, 0, 5), 120, GlyphStep.Cue.HAPTIC_TICK),
                GlyphStep(intArrayOf(2, 5, 0, 0, 5, 2), 120),
                GlyphStep(intArrayOf(1, 2, 5, 5, 2, 1), 160, GlyphStep.Cue.HAPTIC_CLICK),
                GlyphStep(GlyphMath.zero(), 80),
            ) + fullFade()
            CeilingFinalePattern.HARMONIC_SHIMMER -> listOf(
                GlyphStep(intArrayOf(5, 1, 5, 1, 5, 1), 130, GlyphStep.Cue.HAPTIC_TICK),
                GlyphStep(intArrayOf(1, 5, 1, 5, 1, 5), 130),
                GlyphStep(intArrayOf(5, 2, 5, 2, 5, 2), 130),
                GlyphStep(intArrayOf(2, 5, 2, 5, 2, 5), 130),
            ) + fullFade()
            CeilingFinalePattern.HEARTBEAT_CROWN -> listOf(
                GlyphStep(intArrayOf(5, 4, 2, 0, 0, 0), 130, GlyphStep.Cue.HAPTIC_TICK),
                GlyphStep(intArrayOf(1, 1, 0, 0, 0, 0), 90),
                GlyphStep(intArrayOf(5, 5, 4, 2, 0, 0), 150, GlyphStep.Cue.HAPTIC_CLICK),
                GlyphStep(GlyphMath.zero(), 120),
            ) + fullFade()
        }
    }

    /** Generates a finite single-cycle sequence for each of the 9 Low Battery expressions. */
    fun lowBatterySequence(pattern: LowBatteryPattern): List<GlyphStep> = when (pattern) {
        LowBatteryPattern.ONE_TWO_TAP -> listOf(
            // A6 -> A5 twice, pause, then sharp L5 tap on A6 with crisp double-knock cue.
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 4), 120, GlyphStep.Cue.HAPTIC_TICK),
            GlyphStep(intArrayOf(0, 0, 0, 0, 4, 1), 120),
            GlyphStep(GlyphMath.zero(), 100),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 4), 120, GlyphStep.Cue.HAPTIC_TICK),
            GlyphStep(intArrayOf(0, 0, 0, 0, 4, 1), 120),
            GlyphStep(GlyphMath.zero(), 220),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 170, GlyphStep.Cue.LOW_TAP),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 2), 80),
            GlyphStep(GlyphMath.zero(), 40),
        )
        LowBatteryPattern.DYING_EMBER -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 5), 220, GlyphStep.Cue.LOW_TAP),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 4), 180),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 3), 180),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 2), 200),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 1), 240),
            GlyphStep(GlyphMath.zero(), 40),
        )
        LowBatteryPattern.SLOW_HEARTBEAT -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 2, 5), 140, GlyphStep.Cue.LOW_TAP),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 1), 110),
            GlyphStep(intArrayOf(0, 0, 0, 0, 3, 5), 180, GlyphStep.Cue.HAPTIC_TICK),
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 2), 220),
            GlyphStep(GlyphMath.zero(), 40),
        )
        LowBatteryPattern.SINKING_DROP -> listOf(
            GlyphStep(intArrayOf(0, 0, 4, 0, 0, 0), 110),
            GlyphStep(intArrayOf(0, 0, 1, 4, 0, 0), 110),
            GlyphStep(intArrayOf(0, 0, 0, 1, 4, 0), 110),
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 5), 220, GlyphStep.Cue.LOW_TAP),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 2), 140),
            GlyphStep(GlyphMath.zero(), 40),
        )
        LowBatteryPattern.TRIPLE_BLINK -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 110, GlyphStep.Cue.LOW_TAP),
            GlyphStep(GlyphMath.zero(), 95),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 110, GlyphStep.Cue.HAPTIC_TICK),
            GlyphStep(GlyphMath.zero(), 95),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 160, GlyphStep.Cue.HAPTIC_CLICK),
            GlyphStep(GlyphMath.zero(), 40),
        )
        LowBatteryPattern.VOLTAGE_SAG -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 3, 4, 5), 140, GlyphStep.Cue.LOW_TAP),
            GlyphStep(intArrayOf(0, 0, 0, 0, 3, 4), 140),
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 3), 140),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 1), 160),
            GlyphStep(GlyphMath.zero(), 40),
        )
        LowBatteryPattern.FLATLINE_COLLAPSE -> listOf(
            GlyphStep(intArrayOf(0, 0, 4, 4, 0, 0), 150, GlyphStep.Cue.LOW_TAP),
            GlyphStep(intArrayOf(0, 0, 2, 3, 2, 0), 140),
            GlyphStep(intArrayOf(0, 0, 0, 1, 2, 4), 150),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 2), 200),
            GlyphStep(GlyphMath.zero(), 40),
        )
        LowBatteryPattern.LOW_SONAR_PING -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 100, GlyphStep.Cue.LOW_TAP),
            GlyphStep(intArrayOf(0, 0, 0, 0, 4, 2), 110),
            GlyphStep(intArrayOf(0, 0, 0, 3, 1, 0), 110),
            GlyphStep(intArrayOf(0, 0, 2, 0, 0, 0), 120),
            GlyphStep(GlyphMath.zero(), 40),
        )
        LowBatteryPattern.GHOST_BREATH -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 1), 140),
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 3), 180, GlyphStep.Cue.LOW_TAP),
            GlyphStep(intArrayOf(0, 0, 0, 0, 2, 4), 200),
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 2), 180),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 1), 160),
            GlyphStep(GlyphMath.zero(), 40),
        )
    }

    /** Generates a clean Shake Peek sequence for any of the 8 styles. */
    fun shakePeekSequence(
        style: ShakePeekStyle,
        batteryPct: Int,
        tempC: Float,
        holdMs: Long,
    ): List<GlyphStep> {
        val pct = batteryPct.coerceIn(0, 100).toFloat()
        val thermalPct = ((tempC - 22f) / 26f * 100f).coerceIn(0f, 100f)
        val main = when (style) {
            ShakePeekStyle.LINEAR_30 -> GlyphMath.linear30(pct)
            ShakePeekStyle.QUICK_6_COUNT -> {
                val bars = ((pct / 100f) * 6f).roundToInt().coerceIn(1, 6)
                IntArray(6) { i -> if (5 - i < bars) 5 else 0 }
            }
            ShakePeekStyle.SPLIT_BATT_THERMAL -> GlyphMath.splitDual(pct, thermalPct)
            ShakePeekStyle.RISING_SWEEP -> GlyphMath.linear30(pct)
            ShakePeekStyle.CENTER_OUTWARD -> GlyphMath.centerOutward(pct)
            ShakePeekStyle.SINGLE_FRONTIER -> {
                val idx = 5 - ((pct / 100f) * 5.99f).toInt().coerceIn(0, 5)
                IntArray(6) { i -> if (i == idx) 5 else 0 }
            }
            ShakePeekStyle.DOUBLE_TAP_FLASH -> GlyphMath.linear30(pct)
            ShakePeekStyle.TOP_DOWN_DRAIN -> GlyphMath.linear30(pct, topDown = true)
        }
        val intro = when (style) {
            ShakePeekStyle.RISING_SWEEP -> (5 downTo 0).map { i ->
                GlyphStep(IntArray(6) { k -> if (k >= i) main[k] else 0 }, 55)
            }
            ShakePeekStyle.DOUBLE_TAP_FLASH -> listOf(
                GlyphStep(main, 120, GlyphStep.Cue.HAPTIC_TICK),
                GlyphStep(GlyphMath.zero(), 85),
            )
            else -> emptyList()
        }
        val fade = listOf(
            GlyphStep(IntArray(6) { (main[it] - 2).coerceAtLeast(0) }, 90),
            GlyphStep(IntArray(6) { (main[it] - 4).coerceAtLeast(0) }, 90),
            GlyphStep(GlyphMath.zero(), 30),
        )
        return intro + listOf(GlyphStep(main, holdMs.coerceIn(500L, 5000L), GlyphStep.Cue.HAPTIC_TICK)) + fade
    }

    /** Renders a live frame for any of the 8 Sound & Room Bar Mappings. */
    fun soundMappingFrame(
        mapping: SoundMapping,
        levelL: Float,
        levelR: Float,
        bass: Float,
        mid: Float,
        high: Float,
        peakIdx: Int,
        timeSec: Float,
    ): IntArray {
        val avg = ((levelL + levelR) * 0.5f).coerceIn(0f, 1f)
        return when (mapping) {
            SoundMapping.BOTTOM_UP_PEAK -> {
                val out = GlyphMath.linear30(avg * 100f)
                if (peakIdx in 0..5) out[peakIdx] = maxOf(out[peakIdx], 5)
                out
            }
            SoundMapping.SPLIT_LR_STEREO -> GlyphMath.splitDual(levelL * 100f, levelR * 100f)
            SoundMapping.CENTER_OUTWARD -> GlyphMath.centerOutward(avg * 100f)
            SoundMapping.INVERTED_WATERFALL -> GlyphMath.linear30(avg * 100f, topDown = true)
            SoundMapping.BASS_MID_HIGH -> {
                val b = (bass.coerceIn(0f, 1f) * 5f).roundToInt()
                val m = (mid.coerceIn(0f, 1f) * 5f).roundToInt()
                val h = (high.coerceIn(0f, 1f) * 5f).roundToInt()
                intArrayOf(h, h, m, m, b, b)
            }
            SoundMapping.PHOSPHOR_COMET -> {
                val head = 5f - (avg * 5f)
                IntArray(6) { i ->
                    val d = abs(i - head)
                    if (avg < 0.04f) 0 else GlyphMath.phosphorDecay(d * 0.45f, alpha = 2.6f, peak = 5)
                }
            }
            SoundMapping.OUTER_PINCER -> GlyphMath.outerPincer(avg * 100f)
            SoundMapping.SINGLE_SPARK -> {
                if (avg < 0.06f) GlyphMath.zero()
                else {
                    val idx = (5 - (avg * 5.99f).toInt()).coerceIn(0, 5)
                    IntArray(6) { i -> if (i == idx) 5 else 0 }
                }
            }
        }
    }

    /** Reverse Share 7.5 W cutoff finale when donor battery reaches the safety floor. */
    fun reverseShareCutoffSequence(): List<GlyphStep> = listOf(
        GlyphStep(intArrayOf(5, 0, 0, 5, 5, 5), 140, GlyphStep.Cue.HAPTIC_CLICK),
        GlyphStep(intArrayOf(5, 0, 0, 0, 4, 5), 130),
        GlyphStep(intArrayOf(5, 0, 0, 0, 0, 5), 140, GlyphStep.Cue.HAPTIC_TICK),
        GlyphStep(intArrayOf(4, 0, 0, 0, 0, 0), 180, GlyphStep.Cue.LOW_TAP),
        GlyphStep(intArrayOf(2, 0, 0, 0, 0, 0), 140),
        GlyphStep(GlyphMath.zero(), 40),
    )
}
