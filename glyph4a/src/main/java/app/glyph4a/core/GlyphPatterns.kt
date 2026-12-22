package app.glyph4a.core

import app.glyph4a.data.ChargeScaleMode
import app.glyph4a.data.ComposerSlot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Single timed keyframe in a 12-bit snap-attack & phosphor-melt Glyph Bar choreography.
 */
data class GlyphStep(
    val levels: IntArray,
    val durationMs: Long,
    val cue: Cue = Cue.NONE,
    val meltTauMs: Float = 78f,
) {
    enum class Cue {
        NONE,
        SLOT_SOUND,
        FINALE_SLAM,
        DESK_KNOCK,
        ASCEND_1,
        ASCEND_2,
        ASCEND_3,
        LOW_TICK,
        HAPTIC_TICK,
        HAPTIC_CLICK,
        SHAKE_PEEK,
    }

    override fun equals(other: Any?): Boolean =
        other is GlyphStep && levels.contentEquals(other.levels) && durationMs == other.durationMs &&
            cue == other.cue && meltTauMs == other.meltTauMs

    override fun hashCode(): Int =
        31 * (31 * (31 * levels.contentHashCode() + durationMs.hashCode()) + cue.hashCode()) + meltTauMs.hashCode()
}

// ------------------------------------------------------------------ 8 Kinetic 12-Bit Charging Modulators

enum class ChargeFillPattern(val label: String, val caption: String) {
    LIQUID_SURGE("Liquid Surge", "Rising 4000 energy wave from USB-C"),
    GRAVITY_DROPLET("Gravity Droplet", "Accelerating drop + impact shockwave"),
    HEARTBEAT_CONDUIT("Heartbeat Conduit", "Watt-scaled organic lub-dub pulse"),
    PLASMA_LADDER("Plasma Ladder", "Fast 4000 sparks + phosphor trails"),
    SPLIT_POWER_FLOW("Split Power Flow", "A4–A6 battery · A1–A3 watt pulse"),
    CENTER_MAGNET("Center Magnet", "Symmetric pull into A3+A4 core"),
    LIGHTHOUSE_SWEEP("Lighthouse Sweep", "Calm 900 base + 1.8s climbing beam"),
    MINIMAL_FRONTIER("Minimal Frontier", "Nightstand breathing frontier tip"),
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
 * Pure-Kotlin 12-bit (`0..4000`) kinetic charging modulators and deterministic pattern choreographies.
 */
object GlyphPatterns {

    /**
     * Renders a genuinely alive **12-bit (`0..4000`, 30 fps smooth)** frame for all 8 kinetic
     * charging modulators (strictly silent while charging).
     */
    fun chargeFillHwFrame(
        pattern: ChargeFillPattern,
        batteryPct: Float,
        watts: Float,
        tempC: Float,
        timeSec: Float,
        ceilingPct: Int = 100,
        scaleMode: ChargeScaleMode = ChargeScaleMode.FULL_100,
    ): IntArray {
        val pct = batteryPct.coerceIn(0f, 100f)
        val effPct = if (scaleMode == ChargeScaleMode.CEILING_EXACT) {
            (pct / ceilingPct.coerceIn(10, 100) * 100f).coerceIn(0f, 100f)
        } else {
            pct
        }
        val baseLevels = GlyphMath.chargeScaledLevels(pct, ceilingPct, scaleMode, topDown = false)
        // Highest active (frontier) zone index (0 = A1 top .. 5 = A6 bottom)
        val frontier = (0..5).firstOrNull { baseLevels[it] > 0 } ?: 5
        val litCount = (6 - frontier).coerceIn(1, 6)
        val wattNorm = (watts / 45f).coerceIn(0f, 1f)

        return when (pattern) {
            // 1. Liquid Surge (Default): Filled bars hold steady 2200 while a bright 4000 wave climbs A6 -> frontier and flares
            ChargeFillPattern.LIQUID_SURGE -> {
                val cycle = (timeSec * 0.72f) % 1f // 1.38 s organic surge
                val out = IntArray(6) { i ->
                    val lv = baseLevels[i]
                    if (lv == 0) 0 else (2200f * (lv / 5f)).roundToInt().coerceAtLeast(320)
                }
                if (cycle < 0.70f) {
                    val u = cycle / 0.70f
                    val head = 5f - u * (5 - frontier).coerceAtLeast(1)
                    for (i in frontier..5) {
                        val d = abs(i - head)
                        val boost = (1800f * exp(-(d * d * 2.1).toDouble())).roundToInt()
                        out[i] = (out[i] + boost).coerceIn(0, GlyphMath.MAX_HW_LIGHT)
                    }
                } else {
                    // Soft frontier flare & melt down
                    val u = (cycle - 0.70f) / 0.30f
                    val flare = (1800f * exp(-u * 3.8)).roundToInt()
                    out[frontier] = (out[frontier] + flare).coerceIn(0, GlyphMath.MAX_HW_LIGHT)
                }
                out
            }

            // 2. Gravity Droplet: Bright 4000 droplet accelerates from A1 into the charge stack + +600 impact shockwave
            ChargeFillPattern.GRAVITY_DROPLET -> {
                val baseHw = IntArray(6) { i ->
                    val lv = baseLevels[i]
                    if (lv == 0) 0 else (2000f * (lv / 5f)).roundToInt().coerceAtLeast(300)
                }
                val cycle = (timeSec * 0.68f) % 1f
                if (cycle < 0.56f && frontier > 0) {
                    val u = cycle / 0.56f
                    val pos = (u * u) * frontier // Quadratic gravity acceleration A1(0) -> frontier
                    for (i in 0 until frontier) {
                        val d = abs(i - pos)
                        val drop = (4000.0 * exp(-(d * d * 4.5))).roundToInt()
                        baseHw[i] = maxOf(baseHw[i], drop)
                    }
                } else {
                    // Impact ripple shockwave (+600) cascading down the lit stack
                    val u = ((cycle - 0.56f) / 0.44f).coerceIn(0f, 1f)
                    val wavePos = frontier + u * (5 - frontier).coerceAtLeast(1)
                    val decay = exp(-u * 2.6)
                    for (i in frontier..5) {
                        val d = abs(i - wavePos)
                        val ripple = (600.0 * decay * exp(-(d * d * 2.4))).roundToInt()
                        baseHw[i] = (baseHw[i] + ripple).coerceIn(0, GlyphMath.MAX_HW_LIGHT)
                    }
                    if (u < 0.25f) {
                        baseHw[frontier] = (baseHw[frontier] + (1400.0 * (1.0 - u / 0.25)).roundToInt()).coerceAtMost(4000)
                    }
                }
                baseHw
            }

            // 3. Heartbeat Conduit: Organic lub-dub (1600 -> 3600 -> 2100 -> 3000 -> 1600) scaled by charging wattage
            ChargeFillPattern.HEARTBEAT_CONDUIT -> {
                val bpm = 54f + wattNorm * 38f // 54..92 BPM
                val phase = (timeSec * (bpm / 60f)) % 1f
                val pulseHw = when {
                    phase < 0.14f -> {
                        val u = phase / 0.14f
                        1600f + 2000f * (0.5f - 0.5f * cos(PI * u).toFloat())
                    }
                    phase < 0.28f -> {
                        val u = (phase - 0.14f) / 0.14f
                        3600f - 1500f * u
                    }
                    phase < 0.42f -> {
                        val u = (phase - 0.28f) / 0.14f
                        2100f + 900f * (0.5f - 0.5f * cos(PI * u).toFloat())
                    }
                    phase < 0.68f -> {
                        val u = (phase - 0.42f) / 0.26f
                        3000f - 1400f * u
                    }
                    else -> 1600f
                }
                IntArray(6) { i ->
                    val lv = baseLevels[i]
                    if (lv == 0) 0 else (pulseHw * (lv / 5f)).roundToInt().coerceIn(240, GlyphMath.MAX_HW_LIGHT)
                }
            }

            // 4. Plasma Ladder: Fast 4000 micro-sparks zip up A6 -> frontier with phosphor trails (4000 -> 1500 -> 450)
            ChargeFillPattern.PLASMA_LADDER -> {
                val baseHw = IntArray(6) { i ->
                    val lv = baseLevels[i]
                    if (lv == 0) 0 else (1100f * (lv / 5f)).roundToInt()
                }
                val head = 5f - ((timeSec * (4.2f + wattNorm * 2.4f)) % (litCount + 1.5f))
                for (i in frontier..5) {
                    val lag = i - head // trailing below the rising head
                    if (lag >= -0.35f && lag <= 2.6f) {
                        val spark = if (lag < 0f) {
                            (4000.0 * (1.0 + lag / 0.35)).roundToInt()
                        } else {
                            (4000.0 * exp(-lag * 1.05)).roundToInt()
                        }
                        baseHw[i] = maxOf(baseHw[i], spark).coerceIn(0, GlyphMath.MAX_HW_LIGHT)
                    }
                }
                baseHw
            }

            // 5. Split Power Flow: A4-A6 exact battery % fill; A1-A3 kinetic wattage pulse
            ChargeFillPattern.SPLIT_POWER_FLOW -> {
                val split = GlyphMath.splitDual(topPct = 0f, bottomPct = effPct, bottomDownward = false)
                val out = GlyphMath.levelsToHw(split)
                val rateHz = 0.55f + wattNorm * 2.0f
                val peak = 950f + wattNorm * 3050f
                val head = 2f - ((timeSec * rateHz) % 3f) // climbs A3(2) -> A1(0)
                for (i in 0..2) {
                    val d = abs(i - head)
                    val glow = (peak * exp(-(d * d * 2.2).toDouble())).roundToInt()
                    out[i] = glow.coerceIn(if (wattNorm > 0.05f) 180 else 0, GlyphMath.MAX_HW_LIGHT)
                }
                out
            }

            // 6. Center Magnet: Energy pulls symmetrically inward from A1 & A6 into A3+A4 core, expanding with charge
            ChargeFillPattern.CENTER_MAGNET -> {
                val core = GlyphMath.levelsToHw(GlyphMath.centerOutward(effPct), maxHwCap = 2400)
                val u = (timeSec * 0.95f) % 1f
                val ringPos = (1f - u) * 2.2f // pulls from outer (2) inward to core (0)
                for (ring in 0..2) {
                    val d = abs(ring - ringPos)
                    val pull = (2200.0 * exp(-(d * d * 3.0))).roundToInt()
                    core[2 - ring] = (core[2 - ring] + pull).coerceIn(0, GlyphMath.MAX_HW_LIGHT)
                    core[3 + ring] = (core[3 + ring] + pull).coerceIn(0, GlyphMath.MAX_HW_LIGHT)
                }
                core
            }

            // 7. Lighthouse Sweep: Calm 900 base glow on filled bars + hypnotic slow 4000 beam every 1.8s
            ChargeFillPattern.LIGHTHOUSE_SWEEP -> {
                val out = IntArray(6) { i ->
                    val lv = baseLevels[i]
                    if (lv == 0) 0 else (900f * (lv / 5f)).roundToInt().coerceAtLeast(220)
                }
                val cycle = (timeSec / 1.8f) % 1f
                val beam = 5f - cycle * 5.6f
                for (i in frontier..5) {
                    val d = abs(i - beam)
                    val add = (3100.0 * exp(-(d * d * 2.6))).roundToInt()
                    out[i] = (out[i] + add).coerceIn(0, GlyphMath.MAX_HW_LIGHT)
                }
                out
            }

            // 8. Minimal Frontier (Night): Ultra-subtle nightstand mode — only active frontier breathes (400 <-> 1600)
            ChargeFillPattern.MINIMAL_FRONTIER -> {
                val wave = 0.5f - 0.5f * cos(2.0 * PI * (timeSec * 0.38)).toFloat()
                val tipHw = (400f + 1200f * wave).roundToInt()
                IntArray(6) { i ->
                    when {
                        i == frontier -> tipHw
                        i > frontier -> 180 // whisper-dim filled foundation
                        else -> 0
                    }
                }
            }
        }
    }

    /** Quantized 0..5 compatibility wrapper for legacy callers. */
    fun chargeFillFrame(
        pattern: ChargeFillPattern,
        batteryPct: Float,
        watts: Float,
        tempC: Float,
        timeSec: Float,
        ceilingPct: Int = 100,
        scaleMode: ChargeScaleMode = ChargeScaleMode.FULL_100,
    ): IntArray = GlyphMath.hwToLevels(
        chargeFillHwFrame(pattern, batteryPct, watts, tempC, timeSec, ceilingPct, scaleMode),
    )

    /** Generates a finite, one-shot sequence for each of the 9 Charge Ceiling Finale patterns. */
    fun ceilingFinaleSequence(pattern: CeilingFinalePattern): List<GlyphStep> {
        fun fullBloomMelt(): List<GlyphStep> = listOf(
            GlyphStep(GlyphMath.full(5), 540, GlyphStep.Cue.FINALE_SLAM, meltTauMs = 0f),
            GlyphStep(GlyphMath.zero(), 440, GlyphStep.Cue.NONE, meltTauMs = 115f),
            GlyphStep(GlyphMath.zero(), 40, GlyphStep.Cue.NONE, meltTauMs = 0f),
        )

        return when (pattern) {
            CeilingFinalePattern.ONE_TWO_THREE_FULL -> {
                val sweep = listOf(
                    GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 115, GlyphStep.Cue.ASCEND_1, meltTauMs = 60f),
                    GlyphStep(intArrayOf(0, 0, 0, 0, 5, 2), 115, GlyphStep.Cue.ASCEND_2, meltTauMs = 60f),
                    GlyphStep(intArrayOf(0, 0, 0, 5, 2, 1), 130, GlyphStep.Cue.ASCEND_3, meltTauMs = 70f),
                )
                sweep +
                    listOf(GlyphStep(GlyphMath.zero(), 110, meltTauMs = 45f)) +
                    sweep +
                    listOf(GlyphStep(GlyphMath.zero(), 180, meltTauMs = 40f)) +
                    fullBloomMelt()
            }
            CeilingFinalePattern.CENTER_BLOOM -> listOf(
                GlyphStep(intArrayOf(0, 0, 5, 5, 0, 0), 140, GlyphStep.Cue.ASCEND_1),
                GlyphStep(intArrayOf(0, 5, 4, 4, 5, 0), 140, GlyphStep.Cue.ASCEND_2),
                GlyphStep(intArrayOf(5, 4, 3, 3, 4, 5), 150, GlyphStep.Cue.ASCEND_3),
                GlyphStep(GlyphMath.zero(), 180, meltTauMs = 45f),
            ) + fullBloomMelt()
            CeilingFinalePattern.DOUBLE_FLASH_HOLD -> listOf(
                GlyphStep(GlyphMath.full(5), 130, GlyphStep.Cue.ASCEND_1),
                GlyphStep(GlyphMath.zero(), 120, meltTauMs = 45f),
                GlyphStep(GlyphMath.full(5), 130, GlyphStep.Cue.ASCEND_3),
                GlyphStep(GlyphMath.zero(), 180, meltTauMs = 45f),
            ) + fullBloomMelt()
            CeilingFinalePattern.RIPPLE_CASCADE -> {
                val up = (5 downTo 0).mapIndexed { stepIdx, idx ->
                    val cue = when (stepIdx) {
                        0 -> GlyphStep.Cue.ASCEND_1
                        3 -> GlyphStep.Cue.ASCEND_2
                        5 -> GlyphStep.Cue.ASCEND_3
                        else -> GlyphStep.Cue.NONE
                    }
                    GlyphStep(IntArray(6) { i -> if (i == idx) 5 else if (abs(i - idx) == 1) 2 else 0 }, 85, cue, meltTauMs = 55f)
                }
                val down = (1..5).map { idx ->
                    GlyphStep(IntArray(6) { i -> if (i == idx) 5 else if (abs(i - idx) == 1) 2 else 0 }, 75, meltTauMs = 55f)
                }
                up + down + listOf(GlyphStep(GlyphMath.zero(), 160, meltTauMs = 45f)) + fullBloomMelt()
            }
            CeilingFinalePattern.PENDULUM_LOCK -> listOf(
                GlyphStep(intArrayOf(5, 2, 0, 0, 0, 0), 95, GlyphStep.Cue.ASCEND_1),
                GlyphStep(intArrayOf(1, 5, 2, 0, 0, 0), 95),
                GlyphStep(intArrayOf(0, 1, 5, 2, 0, 0), 95),
                GlyphStep(intArrayOf(0, 0, 2, 5, 1, 0), 95, GlyphStep.Cue.ASCEND_2),
                GlyphStep(intArrayOf(0, 0, 0, 2, 5, 1), 95),
                GlyphStep(intArrayOf(0, 0, 0, 0, 2, 5), 95),
                GlyphStep(intArrayOf(0, 0, 2, 5, 1, 0), 95),
                GlyphStep(intArrayOf(0, 0, 5, 5, 0, 0), 150, GlyphStep.Cue.ASCEND_3),
                GlyphStep(GlyphMath.zero(), 180, meltTauMs = 45f),
            ) + fullBloomMelt()
            CeilingFinalePattern.THREE_TWO_ONE_DROP -> {
                val drop = listOf(
                    GlyphStep(intArrayOf(5, 0, 0, 0, 0, 0), 110, GlyphStep.Cue.ASCEND_1),
                    GlyphStep(intArrayOf(2, 5, 0, 0, 0, 0), 110, GlyphStep.Cue.ASCEND_2),
                    GlyphStep(intArrayOf(1, 2, 5, 0, 0, 0), 120, GlyphStep.Cue.ASCEND_3),
                )
                drop + listOf(GlyphStep(GlyphMath.zero(), 100, meltTauMs = 45f)) + drop +
                    listOf(GlyphStep(GlyphMath.zero(), 180, meltTauMs = 45f)) + fullBloomMelt()
            }
            CeilingFinalePattern.ZIPPER_MEET -> listOf(
                GlyphStep(intArrayOf(5, 0, 0, 0, 0, 5), 120, GlyphStep.Cue.ASCEND_1),
                GlyphStep(intArrayOf(2, 5, 0, 0, 5, 2), 120, GlyphStep.Cue.ASCEND_2),
                GlyphStep(intArrayOf(1, 2, 5, 5, 2, 1), 150, GlyphStep.Cue.ASCEND_3),
                GlyphStep(GlyphMath.zero(), 180, meltTauMs = 45f),
            ) + fullBloomMelt()
            CeilingFinalePattern.HARMONIC_SHIMMER -> listOf(
                GlyphStep(intArrayOf(5, 1, 5, 1, 5, 1), 130, GlyphStep.Cue.ASCEND_1),
                GlyphStep(intArrayOf(1, 5, 1, 5, 1, 5), 130, GlyphStep.Cue.ASCEND_2),
                GlyphStep(intArrayOf(5, 2, 5, 2, 5, 2), 130, GlyphStep.Cue.ASCEND_3),
                GlyphStep(GlyphMath.zero(), 180, meltTauMs = 45f),
            ) + fullBloomMelt()
            CeilingFinalePattern.HEARTBEAT_CROWN -> listOf(
                GlyphStep(intArrayOf(5, 4, 2, 0, 0, 0), 130, GlyphStep.Cue.ASCEND_1),
                GlyphStep(intArrayOf(1, 1, 0, 0, 0, 0), 90),
                GlyphStep(intArrayOf(5, 5, 4, 2, 0, 0), 150, GlyphStep.Cue.ASCEND_3),
                GlyphStep(GlyphMath.zero(), 180, meltTauMs = 45f),
            ) + fullBloomMelt()
        }
    }

    /** Generates a finite single-cycle sequence for each of the 9 Low Battery expressions. */
    fun lowBatterySequence(pattern: LowBatteryPattern): List<GlyphStep> = when (pattern) {
        LowBatteryPattern.ONE_TWO_TAP -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 4), 115, GlyphStep.Cue.LOW_TICK, meltTauMs = 55f),
            GlyphStep(intArrayOf(0, 0, 0, 0, 4, 1), 115, GlyphStep.Cue.LOW_TICK, meltTauMs = 55f),
            GlyphStep(GlyphMath.zero(), 105, meltTauMs = 40f),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 4), 115, GlyphStep.Cue.LOW_TICK, meltTauMs = 55f),
            GlyphStep(intArrayOf(0, 0, 0, 0, 4, 1), 115, GlyphStep.Cue.LOW_TICK, meltTauMs = 55f),
            GlyphStep(GlyphMath.zero(), 220, meltTauMs = 40f),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 210, GlyphStep.Cue.DESK_KNOCK, meltTauMs = 0f),
            GlyphStep(GlyphMath.zero(), 280, meltTauMs = 95f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
        LowBatteryPattern.DYING_EMBER -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 5), 240, GlyphStep.Cue.DESK_KNOCK),
            GlyphStep(GlyphMath.zero(), 520, meltTauMs = 170f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
        LowBatteryPattern.SLOW_HEARTBEAT -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 2, 5), 140, GlyphStep.Cue.LOW_TICK),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 1), 110),
            GlyphStep(intArrayOf(0, 0, 0, 0, 3, 5), 190, GlyphStep.Cue.DESK_KNOCK),
            GlyphStep(GlyphMath.zero(), 340, meltTauMs = 115f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
        LowBatteryPattern.SINKING_DROP -> listOf(
            GlyphStep(intArrayOf(0, 0, 4, 0, 0, 0), 105, GlyphStep.Cue.HAPTIC_TICK),
            GlyphStep(intArrayOf(0, 0, 1, 4, 0, 0), 105),
            GlyphStep(intArrayOf(0, 0, 0, 1, 4, 0), 105),
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 5), 210, GlyphStep.Cue.DESK_KNOCK),
            GlyphStep(GlyphMath.zero(), 280, meltTauMs = 95f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
        LowBatteryPattern.TRIPLE_BLINK -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 110, GlyphStep.Cue.LOW_TICK),
            GlyphStep(GlyphMath.zero(), 95, meltTauMs = 40f),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 110, GlyphStep.Cue.LOW_TICK),
            GlyphStep(GlyphMath.zero(), 95, meltTauMs = 40f),
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 180, GlyphStep.Cue.DESK_KNOCK),
            GlyphStep(GlyphMath.zero(), 260, meltTauMs = 90f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
        LowBatteryPattern.VOLTAGE_SAG -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 3, 4, 5), 150, GlyphStep.Cue.DESK_KNOCK),
            GlyphStep(intArrayOf(0, 0, 0, 0, 3, 4), 150),
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 3), 150),
            GlyphStep(GlyphMath.zero(), 280, meltTauMs = 100f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
        LowBatteryPattern.FLATLINE_COLLAPSE -> listOf(
            GlyphStep(intArrayOf(0, 0, 4, 4, 0, 0), 150, GlyphStep.Cue.LOW_TICK),
            GlyphStep(intArrayOf(0, 0, 2, 3, 2, 0), 140),
            GlyphStep(intArrayOf(0, 0, 0, 1, 2, 4), 150, GlyphStep.Cue.DESK_KNOCK),
            GlyphStep(GlyphMath.zero(), 320, meltTauMs = 110f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
        LowBatteryPattern.LOW_SONAR_PING -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 5), 110, GlyphStep.Cue.DESK_KNOCK),
            GlyphStep(intArrayOf(0, 0, 0, 0, 4, 2), 115),
            GlyphStep(intArrayOf(0, 0, 0, 3, 1, 0), 115),
            GlyphStep(intArrayOf(0, 0, 2, 0, 0, 0), 120),
            GlyphStep(GlyphMath.zero(), 240, meltTauMs = 90f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
        LowBatteryPattern.GHOST_BREATH -> listOf(
            GlyphStep(intArrayOf(0, 0, 0, 0, 0, 1), 140),
            GlyphStep(intArrayOf(0, 0, 0, 0, 1, 3), 180, GlyphStep.Cue.DESK_KNOCK),
            GlyphStep(intArrayOf(0, 0, 0, 0, 2, 4), 200),
            GlyphStep(GlyphMath.zero(), 380, meltTauMs = 135f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
    }

    /** Generates a clean Shake Peek sequence for any of the 8 styles with phosphor melt exit. */
    fun shakePeekSequence(
        style: ShakePeekStyle,
        batteryPct: Int,
        tempC: Float,
        holdMs: Long,
    ): List<GlyphStep> {
        val pct = batteryPct.coerceIn(0, 100).toFloat()
        val thermalPct = ((tempC - 22f) / 26f * 100f).coerceIn(0f, 100f)
        val main = when (style) {
            ShakePeekStyle.LINEAR_30 -> GlyphMath.linear30Clamped(pct)
            ShakePeekStyle.QUICK_6_COUNT -> {
                val bars = ((pct / 100f) * 6f).roundToInt().coerceIn(1, 6)
                IntArray(6) { i -> if (5 - i < bars) 5 else 0 }
            }
            ShakePeekStyle.SPLIT_BATT_THERMAL -> GlyphMath.splitDual(pct, thermalPct)
            ShakePeekStyle.RISING_SWEEP -> GlyphMath.linear30Clamped(pct)
            ShakePeekStyle.CENTER_OUTWARD -> GlyphMath.centerOutward(pct)
            ShakePeekStyle.SINGLE_FRONTIER -> {
                val idx = 5 - ((pct / 100f) * 5.99f).toInt().coerceIn(0, 5)
                IntArray(6) { i -> if (i == idx) 5 else 0 }
            }
            ShakePeekStyle.DOUBLE_TAP_FLASH -> GlyphMath.linear30Clamped(pct)
            ShakePeekStyle.TOP_DOWN_DRAIN -> GlyphMath.linear30Clamped(pct, topDown = true)
        }
        val intro = when (style) {
            ShakePeekStyle.RISING_SWEEP -> (5 downTo 0).map { i ->
                GlyphStep(IntArray(6) { k -> if (k >= i) main[k] else 0 }, 52, meltTauMs = 45f)
            }
            ShakePeekStyle.DOUBLE_TAP_FLASH -> listOf(
                GlyphStep(main, 120, GlyphStep.Cue.HAPTIC_TICK, meltTauMs = 45f),
                GlyphStep(GlyphMath.zero(), 85, meltTauMs = 35f),
            )
            else -> emptyList()
        }
        return intro + listOf(
            GlyphStep(main, holdMs.coerceIn(500L, 5000L), GlyphStep.Cue.SHAKE_PEEK, meltTauMs = 0f),
            GlyphStep(GlyphMath.zero(), 320, meltTauMs = 110f),
            GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
        )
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

    fun reverseShareCutoffSequence(): List<GlyphStep> = listOf(
        GlyphStep(intArrayOf(5, 0, 0, 5, 5, 5), 140, GlyphStep.Cue.LOW_TICK),
        GlyphStep(intArrayOf(5, 0, 0, 0, 4, 5), 130),
        GlyphStep(intArrayOf(5, 0, 0, 0, 0, 5), 140, GlyphStep.Cue.LOW_TICK),
        GlyphStep(intArrayOf(5, 0, 0, 0, 0, 0), 220, GlyphStep.Cue.DESK_KNOCK),
        GlyphStep(GlyphMath.zero(), 320, meltTauMs = 110f),
        GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
    )

    fun completionBloomSequence(): List<GlyphStep> = listOf(
        GlyphStep(intArrayOf(0, 0, 5, 5, 0, 0), 130, GlyphStep.Cue.ASCEND_1),
        GlyphStep(intArrayOf(0, 5, 4, 4, 5, 0), 130, GlyphStep.Cue.ASCEND_2),
        GlyphStep(GlyphMath.full(5), 420, GlyphStep.Cue.FINALE_SLAM),
        GlyphStep(GlyphMath.zero(), 360, meltTauMs = 110f),
        GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f),
    )

    fun composerSlotToSteps(slot: ComposerSlot, soundCue: GlyphStep.Cue = GlyphStep.Cue.SLOT_SOUND): List<GlyphStep> {
        val stepMs = (60_000L / (slot.bpm.coerceIn(60, 240) * 2)).coerceAtLeast(65L)
        val lastNonEmpty = slot.steps.indexOfLast { col -> col.any { it > 0 } }.coerceAtLeast(0)
        val out = ArrayList<GlyphStep>(lastNonEmpty + 3)
        var soundFired = false
        for (c in 0..lastNonEmpty) {
            val col = slot.steps[c].copyOf()
            val hasHit = col.any { it > 0 }
            val cue = when {
                !soundFired && hasHit -> { soundFired = true; soundCue }
                hasHit && col.any { it >= 5 } -> GlyphStep.Cue.HAPTIC_TICK
                else -> GlyphStep.Cue.NONE
            }
            out.add(GlyphStep(col, stepMs, cue, meltTauMs = 65f))
        }
        out.add(GlyphStep(GlyphMath.zero(), 260, meltTauMs = 95f))
        out.add(GlyphStep(GlyphMath.zero(), 40, meltTauMs = 0f))
        return out
    }
}
