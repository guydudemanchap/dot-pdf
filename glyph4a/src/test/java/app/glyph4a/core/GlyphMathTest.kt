package app.glyph4a.core

import app.glyph4a.data.AudioChannel
import app.glyph4a.data.BuiltInChime
import app.glyph4a.data.ChargeScaleMode
import app.glyph4a.data.ComposerSlot
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.HapticPunch
import app.glyph4a.data.LowCooldown
import app.glyph4a.data.ProfileCodec
import app.glyph4a.data.SoundMaxDuration
import app.glyph4a.data.SoundSlotConfig
import app.glyph4a.data.SoundSourceType
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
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
        assertArrayEquals(intArrayOf(5, 5, 5, 0, 0, 0), GlyphMath.linear30(50f, topDown = true))
    }

    @Test
    fun chargeScaleModes_clamped100AndCeilingExact() {
        // Clamped 0-100%: 1% MUST light A6=L1; 99% caps at 29/30 so only 100% locks A1=L5
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 0), GlyphMath.linear30Clamped(0f))
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 1), GlyphMath.linear30Clamped(1f))
        assertArrayEquals(intArrayOf(4, 5, 5, 5, 5, 5), GlyphMath.linear30Clamped(99f))
        assertArrayEquals(intArrayOf(5, 5, 5, 5, 5, 5), GlyphMath.linear30Clamped(100f))

        // 0% -> Ceiling Exact Scale at 90%: 3% = 1 stage (A6=L1), 15% = 1 bar (A6=L5), 90% = full 30/30
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 1), GlyphMath.linear30Ceiling(3f, 90))
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 5), GlyphMath.linear30Ceiling(15f, 90))
        assertArrayEquals(intArrayOf(0, 0, 0, 5, 5, 5), GlyphMath.linear30Ceiling(45f, 90))
        assertArrayEquals(intArrayOf(5, 5, 5, 5, 5, 5), GlyphMath.linear30Ceiling(90f, 90))
    }

    @Test
    fun volumeSteps_exactTwoLevelsPerClick() {
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 0), GlyphMath.volumeSteps(0, 15))
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 2), GlyphMath.volumeSteps(1, 15))
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 1, 5), GlyphMath.volumeSteps(3, 15))
        assertArrayEquals(intArrayOf(0, 0, 0, 4, 5, 5), GlyphMath.volumeSteps(7, 15))
        assertArrayEquals(intArrayOf(5, 5, 5, 5, 5, 5), GlyphMath.volumeSteps(15, 15))
    }

    @Test
    fun bipolar_centerLockAndDirectionalClimb() {
        val locked = GlyphMath.bipolar(0.3f, maxAbs = 20f, deadband = 0.5f)
        assertTrue(locked.locked)
        assertEquals(0, locked.signedSteps)
        assertArrayEquals(intArrayOf(0, 0, 5, 5, 0, 0), locked.levels)

        val pos = GlyphMath.bipolar(20f, maxAbs = 20f, deadband = 0.5f)
        assertFalse(pos.locked)
        assertEquals(15, pos.signedSteps)
        assertArrayEquals(intArrayOf(5, 5, 5, 0, 0, 0), pos.levels)

        val neg = GlyphMath.bipolar(-20f, maxAbs = 20f, deadband = 0.5f)
        assertFalse(neg.locked)
        assertEquals(-15, neg.signedSteps)
        assertArrayEquals(intArrayOf(0, 0, 0, 5, 5, 5), neg.levels)
    }

    @Test
    fun splitDual_independentHalvesAndDownwardMode() {
        assertArrayEquals(intArrayOf(5, 5, 5, 0, 0, 0), GlyphMath.splitDual(100f, 0f))
        assertArrayEquals(intArrayOf(0, 0, 0, 0, 0, 5), GlyphMath.splitDual(0f, 33.34f, bottomDownward = false))
        assertArrayEquals(intArrayOf(0, 0, 0, 5, 0, 0), GlyphMath.splitDual(0f, 33.34f, bottomDownward = true))
    }

    @Test
    fun snapAttackAndPhosphorMelt12Bit_smoothEnvelope() {
        // 15 ms snap attack rises monotonically to 4000
        val a0 = GlyphMath.snapAttack12Bit(0, 4000, 0L)
        val a7 = GlyphMath.snapAttack12Bit(0, 4000, 7L)
        val a15 = GlyphMath.snapAttack12Bit(0, 4000, 15L)
        assertEquals(0, a0)
        assertTrue(a7 in 2000..3900)
        assertEquals(4000, a15)

        // Exponential phosphor melt decays 4000 -> ~1800 -> ~700 -> ~220 -> 0
        val m0 = GlyphMath.phosphorMelt12Bit(4000, 0, 0L, tauMs = 82f)
        val m65 = GlyphMath.phosphorMelt12Bit(4000, 0, 65L, tauMs = 82f)
        val m140 = GlyphMath.phosphorMelt12Bit(4000, 0, 140L, tauMs = 82f)
        val m240 = GlyphMath.phosphorMelt12Bit(4000, 0, 240L, tauMs = 82f)
        val m500 = GlyphMath.phosphorMelt12Bit(4000, 0, 500L, tauMs = 82f)
        assertEquals(4000, m0)
        assertTrue("Expected m65 near 1800, got $m65", m65 in 1500..2100)
        assertTrue("Expected m140 near 700, got $m140", m140 in 500..950)
        assertTrue("Expected m240 near 220, got $m240", m240 in 120..360)
        assertEquals(0, m500)
    }

    @Test
    fun nightDimAndMasterCap_scheduleComputation() {
        val cfg = GlyphConfig(
            masterBrightnessCapPct = 80,
            nightDimEnabled = true,
            nightDimStartHour = 22,
            nightDimEndHour = 7,
            nightDimMaxHwLight = 900,
        )
        assertTrue(GlyphEngine.isHourInSchedule(23, 22, 7))
        assertTrue(GlyphEngine.isHourInSchedule(3, 22, 7))
        assertFalse(GlyphEngine.isHourInSchedule(14, 22, 7))
        // Daytime: 80% of 4000 = 3200
        assertEquals(3200, GlyphEngine.effectiveMaxHwLight(cfg, eventCapPct = 100, hourOfDay = 14))
        // Nighttime: capped strictly to 900
        assertEquals(900, GlyphEngine.effectiveMaxHwLight(cfg, eventCapPct = 100, hourOfDay = 23))
    }

    @Test
    fun semanticAcousticChimes_cleanlyNormalizedTo072AndCuratedPerSlot() {
        assertEquals(5, EventSlot.CEILING_FINALE.curatedChimes.size)
        assertEquals(5, EventSlot.LOW_BATTERY.curatedChimes.size)
        assertEquals(3, EventSlot.REVERSE_FLOOR.curatedChimes.size)
        assertTrue(BuiltInChime.WARM_RESOLVE in EventSlot.CEILING_FINALE.curatedChimes)
        assertTrue(BuiltInChime.LOW_DESK_TAP in EventSlot.LOW_BATTERY.curatedChimes)
        assertFalse(BuiltInChime.POWER_DOWN in EventSlot.CEILING_FINALE.curatedChimes)

        for (chime in BuiltInChime.entries) {
            val pcm = GlyphAudio.synthesizeChimeStereo(chime)
            if (chime == BuiltInChime.SILENT) {
                assertEquals(0, pcm.size)
            } else {
                assertTrue("${chime.name} must be stereo even length", pcm.isNotEmpty() && pcm.size % 2 == 0)
                val peak = pcm.maxOf { abs(it.toInt()) } / 32767.0
                assertTrue("${chime.name} peak=$peak must be cleanly normalized near 0.72 (zero clip)", peak in 0.65..0.76)
            }
        }
    }

    @Test
    fun kineticChargingModulators_all8ProduceAlive12BitMotion() {
        assertEquals(8, ChargeFillPattern.entries.size)
        for (mod in ChargeFillPattern.entries) {
            val f0 = GlyphPatterns.chargeFillHwFrame(mod, batteryPct = 62f, watts = 36f, tempC = 33f, timeSec = 0.05f, ceilingPct = 90)
            val f1 = GlyphPatterns.chargeFillHwFrame(mod, batteryPct = 62f, watts = 36f, tempC = 33f, timeSec = 0.45f, ceilingPct = 90)
            val f2 = GlyphPatterns.chargeFillHwFrame(mod, batteryPct = 62f, watts = 36f, tempC = 33f, timeSec = 0.95f, ceilingPct = 90)
            for (f in listOf(f0, f1, f2)) {
                assertEquals(6, f.size)
                assertTrue("${mod.name} must stay within 0..4000", f.all { it in 0..4000 })
                assertTrue("${mod.name} must light at least one zone", f.any { it > 0 })
            }
            val moves = !f0.contentEquals(f1) || !f1.contentEquals(f2)
            assertTrue("${mod.name} must be kinetic over time", moves)
        }
    }

    @Test
    fun ceilingFinaleAndLowBatterySequences_triSensoryKeyframes() {
        val finale = GlyphPatterns.ceilingFinaleSequence(CeilingFinalePattern.ONE_TWO_THREE_FULL)
        assertTrue(finale.any { it.cue == GlyphStep.Cue.ASCEND_1 })
        assertTrue(finale.any { it.cue == GlyphStep.Cue.ASCEND_3 })
        assertTrue(finale.any { it.durationMs == 180L && it.levels.contentEquals(GlyphMath.zero()) })
        assertTrue(finale.any { it.cue == GlyphStep.Cue.FINALE_SLAM && it.levels.contentEquals(GlyphMath.full(5)) })
        assertArrayEquals(GlyphMath.zero(), finale.last().levels)

        val low = GlyphPatterns.lowBatterySequence(LowBatteryPattern.ONE_TWO_TAP)
        assertTrue(low.any { it.cue == GlyphStep.Cue.LOW_TICK })
        assertTrue(low.any { it.durationMs == 220L && it.levels.contentEquals(GlyphMath.zero()) })
        assertTrue(low.any { it.cue == GlyphStep.Cue.DESK_KNOCK && it.levels[5] == 5 })
        assertArrayEquals(GlyphMath.zero(), low.last().levels)
    }

    @Test
    fun profileCodec_fullRoundTripPreservesCustomAudioAndComposerSlots() {
        val customSlot = ComposerSlot(
            index = 2,
            name = "Desk Signal",
            bpm = 160,
            steps = List(16) { c -> if (c == 0) intArrayOf(5, 0, 0, 0, 0, 5) else IntArray(6) },
        )
        val original = GlyphConfig(
            audioChannel = AudioChannel.ALARM,
            globalHapticPunch = HapticPunch.HEAVY,
            masterBrightnessCapPct = 75,
            nightDimEnabled = true,
            nightDimMaxHwLight = 900,
            lowBatteryCooldown = LowCooldown.FIVE_MIN,
            respectDnd = true,
            chargeScaleMode = ChargeScaleMode.CEILING_EXACT,
            soundSlots = GlyphConfig().soundSlots + (EventSlot.CEILING_FINALE to SoundSlotConfig(
                sourceType = SoundSourceType.IMPORTED_FILE,
                chime = BuiltInChime.WARM_RESOLVE,
                customUri = "content://com.android.externalstorage/chime.flac",
                customTitle = "Studio Chime",
                trimStartMs = 1500L,
                maxDuration = SoundMaxDuration.SEC_2_5,
                gainPct = 135,
                syncGlyphToAudio = true,
            )),
            composerSlots = GlyphConfig().composerSlots.mapIndexed { i, s -> if (i == 2) customSlot else s },
        )

        val json = ProfileCodec.encodeConfig(original)
        val decoded = ProfileCodec.decodeConfig(json)
        assertNotNull(decoded)
        assertEquals(AudioChannel.ALARM, decoded!!.audioChannel)
        assertEquals(HapticPunch.HEAVY, decoded.globalHapticPunch)
        assertEquals(ChargeScaleMode.CEILING_EXACT, decoded.chargeScaleMode)
        assertEquals(LowCooldown.FIVE_MIN, decoded.lowBatteryCooldown)
        assertEquals(true, decoded.respectDnd)
        val finSound = decoded.soundFor(EventSlot.CEILING_FINALE)
        assertEquals(SoundSourceType.IMPORTED_FILE, finSound.sourceType)
        assertEquals("Studio Chime", finSound.customTitle)
        assertEquals(1500L, finSound.trimStartMs)
        assertEquals(SoundMaxDuration.SEC_2_5, finSound.maxDuration)
        assertEquals(135, finSound.gainPct)
        assertTrue(finSound.syncGlyphToAudio)
        assertEquals("Desk Signal", decoded.composerSlots[2].name)
        assertEquals(160, decoded.composerSlots[2].bpm)
        assertArrayEquals(intArrayOf(5, 0, 0, 0, 0, 5), decoded.composerSlots[2].steps[0])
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
        val values = (0..5).map { GlyphEngine.hardwareLuminance(it) }
        assertEquals(0, values.first())
        assertEquals(4000, values.last())
        for (i in 1 until values.size) {
            assertTrue("Expected L$i > L${i - 1}", values[i] > values[i - 1])
            assertTrue("Expected L$i <= 4095", values[i] <= 4095)
        }
    }
}
