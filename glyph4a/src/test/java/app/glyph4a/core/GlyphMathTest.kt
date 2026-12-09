package app.glyph4a.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class GlyphMathTest {

    @Test
    fun linear30_boundariesAndMidpoint() {
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 0), GlyphMath.linear30(0f))
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 1), GlyphMath.linear30(3.33f))
        assertArrayEquals(intArrayOf(0, 0, 0, 5, 5, 5), GlyphMath.linear30(50f))
        assertArrayEquals(intArrayOf(5, 5, 5, 5, 5, 5), GlyphMath.linear30(100f))
        // Top-down fill
        assertArrayEquals(intArrayOf(5, 5, 5, 0, 0, 0), GlyphMath.linear30(50f, topDown = true))
    }

    @Test
    fun volumeSteps_exactTwoLevelsPerClick() {
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 0), GlyphMath.volumeSteps(0, 15))
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 2), GlyphMath.volumeSteps(1, 15))
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 1, 5), GlyphMath.volumeSteps(3, 15))
        assertArrayEquals(intArrayOf(0, 0, 0, 5, 5, 5), GlyphMath.volumeSteps(7, 15).let {
            // 7 clicks = 14 steps -> [0, 0, 0, 4, 5, 5]
            assertArrayEquals(intArrayOf(0, 0, 0, 4, 5, 5), it)
            GlyphMath.linear30Steps(15)
        })
        assertArrayEquals(intArrayOf(5, 5, 5, 5, 5, 5), GlyphMath.volumeSteps(15, 15))
    }

    @Test
    fun bipolar_centerLockAndDirectionalClimb() {
        // Within ±0.5° deadband -> A3 + A4 (indices 2, 3) locked at L5
        val locked = GlyphMath.bipolar(0.3f, maxAbs = 20f, deadband = 0.5f)
        assertTrue(locked.locked)
        assertEquals(0, locked.signedSteps)
        assertArrayEquals(intArrayOf(0, 0, 5, 5, 0, 0), locked.levels)

        // Positive full scale -> climbs A3..A1 (indices 2, 1, 0)
        val pos = GlyphMath.bipolar(20f, maxAbs = 20f, deadband = 0.5f)
        assertFalse(pos.locked)
        assertEquals(15, pos.signedSteps)
        assertArrayEquals(intArrayOf(5, 5, 5, 0, 0, 0), pos.levels)

        // Negative full scale -> descends A4..A6 (indices 3, 4, 5)
        val neg = GlyphMath.bipolar(-20f, maxAbs = 20f, deadband = 0.5f)
        assertFalse(neg.locked)
        assertEquals(-15, neg.signedSteps)
        assertArrayEquals(intArrayOf(0, 0, 0, 5, 5, 5), neg.levels)
    }

    @Test
    fun splitDual_independentHalvesAndDownwardMode() {
        // 100% top, 0% bottom
        assertArrayEquals(intArrayOf(5, 5, 5, 0, 0, 0), GlyphMath.splitDual(100f, 0f))
        // 0% top, 33.3% bottom (5 steps): upward fills A6=5; downward fills A4=5
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 5), GlyphMath.splitDual(0f, 33.34f, bottomDownward = false))
        assertArrayEquals(intArrayOf(0, 0, 0, 5, 0, 0), GlyphMath.splitDual(0f, 33.34f, bottomDownward = true))
    }

    @Test
    fun phosphorDecay_monotonicExponential() {
        val t0 = GlyphMath.phosphorDecay(0f, alpha = 3.0f, peak = 5)
        val t1 = GlyphMath.phosphorDecay(0.25f, alpha = 3.0f, peak = 5)
        val t2 = GlyphMath.phosphorDecay(0.75f, alpha = 3.0f, peak = 5)
        val t3 = GlyphMath.phosphorDecay(2.0f, alpha = 3.0f, peak = 5)
        assertEquals(5, t0)
        assertTrue(t0 >= t1 && t1 >= t2 && t2 >= t3)
        assertEquals(0, t3)
    }

    @Test
    fun reverseShareFrame_tracksReserveAndDownwardWatts() {
        val idle = GlyphMath.reverseShareFrame(batteryPct = 100, floorPct = 30, outgoingWatts = 0f, timeSec = 0f)
        assertArrayEquals(intArrayOf(5, 5, 5, 0, 0, 0), idle)

        val active = GlyphMath.reverseShareFrame(batteryPct = 65, floorPct = 30, outgoingWatts = 7.5f, timeSec = 0.4f)
        // Reserve 50% of (30..100) -> 7 or 8 steps on A1..A3; lower half A4..A6 at full 7.5W = L5
        assertTrue(active[2] == 5)
        assertEquals(5, active[3])
        assertEquals(5, active[4])
        assertEquals(5, active[5])
    }

    @Test
    fun ceilingFinaleAndLowBatterySequences_endCleanlyInZero() {
        val finale = GlyphPatterns.ceilingFinaleSequence(CeilingFinalePattern.ONE_TWO_THREE_FULL)
        assertTrue(finale.any { it.cue == GlyphStep.Cue.FINALE_SOUND && it.levels.contentEquals(intArrayOf(5, 5, 5, 5, 5, 5)) })
        assertArrayEquals(GlyphMath.zero(), finale.last().levels)

        val low = GlyphPatterns.lowBatterySequence(LowBatteryPattern.ONE_TWO_TAP)
        assertTrue(low.any { it.cue == GlyphStep.Cue.LOW_TAP && it.levels[5] == 5 })
        assertArrayEquals(GlyphMath.zero(), low.last().levels)
    }

    @Test
    fun stateCodeAndVectorFormatting() {
        assertEquals(0, GlyphMath.stateCode(GlyphMath.zero()))
        assertEquals(46_655, GlyphMath.stateCode(GlyphMath.full(5)))
        assertEquals("L[5,4,3,2,1,0]", GlyphMath.formatVector(intArrayOf(5, 4, 3, 2, 1, 0)))
    }

    @Test
    fun pitchCore_detects440HzAnd82HzSine() {
        val sr = 44_100
        val a4 = ShortArray(2048) { i -> (sin(2.0 * PI * 440.0 * i / sr) * 20_000.0).toInt().toShort() }
        val rA4 = PitchCore.detect(a4, sr)
        assertNotNull(rA4)
        assertEquals("A", rA4!!.note)
        assertEquals(4, rA4.octave)
        assertTrue(abs(rA4.cents) < 3f)

        val e2 = ShortArray(2048) { i -> (sin(2.0 * PI * 82.41 * i / sr) * 20_000.0).toInt().toShort() }
        val rE2 = PitchCore.detect(e2, sr)
        assertNotNull(rE2)
        assertEquals("E", rE2!!.note)
        assertEquals(2, rE2.octave)
    }

    @Test
    fun hardwareLuminance_strictlyMonotonicWithin12BitRange() {
        val values = (0..5).map { app.glyph4a.hardware.GlyphEngine.hardwareLuminance(it) }
        assertEquals(0, values.first())
        assertEquals(4000, values.last())
        for (i in 1 until values.size) {
            assertTrue("Expected L$i > L${i - 1}", values[i] > values[i - 1])
            assertTrue("Expected L$i <= 4095", values[i] <= 4095)
        }
    }
}
