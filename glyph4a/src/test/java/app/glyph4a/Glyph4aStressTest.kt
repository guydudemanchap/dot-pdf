package app.glyph4a

import app.glyph4a.core.CeilingFinalePattern
import app.glyph4a.core.ChargeFillPattern
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphPatterns
import app.glyph4a.core.LowBatteryPattern
import app.glyph4a.core.ShakePeekStyle
import app.glyph4a.core.SoundMapping
import app.glyph4a.data.ChargeScaleMode
import app.glyph4a.data.ComposerSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.ProfileCodec
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphOwner
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class Glyph4aStressTest {

    @Test
    fun zoneAndBrightnessSweepsAcrossA1ToA6AndAllLightLevels() {
        val levelsPct = listOf(0, 25, 50, 75, 100)

        // 1. Individual zone sweep (A1..A6) across 0%..100%
        for (zone in 0 until GlyphMath.ZONES) {
            for (pct in levelsPct) {
                val lv = (pct / 20f).roundToInt().coerceIn(0, GlyphMath.MAX_LEVEL)
                val frame = IntArray(GlyphMath.ZONES) { i -> if (i == zone) lv else 0 }
                GlyphEngine.pushLiveFrame(GlyphOwner.PREVIEW, frame, "Zone A${zone + 1} $pct%")
                val current = GlyphEngine.levels.value
                val hw = GlyphEngine.hwLevels.value
                assertEquals(6, current.size)
                assertEquals(lv, current[zone])
                assertTrue(hw[zone] in 0..GlyphMath.MAX_HW_LIGHT)
                for (other in 0 until GlyphMath.ZONES) {
                    if (other != zone) assertEquals(0, current[other])
                }
            }
        }

        // 2. Simultaneous all-zone sweep across 0%..100% + brightness cap & Night Dim
        for (pct in levelsPct) {
            val lv = (pct / 20f).roundToInt().coerceIn(0, GlyphMath.MAX_LEVEL)
            GlyphEngine.pushLiveFrame(GlyphOwner.PREVIEW, GlyphMath.full(lv), "All $pct%", eventCapPct = pct.coerceAtLeast(15))
            assertTrue(GlyphEngine.hwLevels.value.all { it in 0..GlyphMath.MAX_HW_LIGHT })
        }

        val nightCfg = GlyphConfig(nightDimEnabled = true, nightDimStartHour = 22, nightDimEndHour = 7, nightDimMaxHwLight = 900)
        assertEquals(900, GlyphEngine.effectiveMaxHwLight(nightCfg, eventCapPct = 100, hourOfDay = 23))
        assertEquals(4000, GlyphEngine.effectiveMaxHwLight(nightCfg, eventCapPct = 100, hourOfDay = 14))

        GlyphEngine.allOff()
        assertEquals(GlyphOwner.IDLE, GlyphEngine.owner.value)
        assertTrue(GlyphEngine.levels.value.all { it == 0 })
        assertTrue(GlyphEngine.hwLevels.value.all { it == 0 })
    }

    @Test
    fun allBuiltInPatternsAndModulatorsProduceBoundedFiniteOutput() {
        // All 8 kinetic 12-bit charge modulators across 0..100% and both scale modes
        for (p in ChargeFillPattern.entries) {
            for (scale in ChargeScaleMode.entries) {
                for (pct in listOf(0f, 15f, 50f, 80f, 99f, 100f)) {
                    for (t in listOf(0f, 0.33f, 0.75f, 1.5f, 4.2f)) {
                        val hw = GlyphPatterns.chargeFillHwFrame(p, pct, watts = 33f, tempC = 34f, timeSec = t, ceilingPct = 85, scaleMode = scale)
                        assertEquals(6, hw.size)
                        assertTrue("Out of bounds for $p at $pct% t=$t", hw.all { it in 0..GlyphMath.MAX_HW_LIGHT })
                    }
                }
            }
        }

        // All 9 ceiling finales end at zero
        for (p in CeilingFinalePattern.entries) {
            val seq = GlyphPatterns.ceilingFinaleSequence(p)
            assertTrue(seq.isNotEmpty())
            assertTrue(seq.all { it.levels.size == 6 && it.durationMs > 0 })
            assertTrue("Finale $p must settle to all-off", seq.last().levels.all { it == 0 })
        }

        // All 9 low battery patterns end at zero
        for (p in LowBatteryPattern.entries) {
            val seq = GlyphPatterns.lowBatterySequence(p)
            assertTrue(seq.isNotEmpty())
            assertTrue(seq.last().levels.all { it == 0 })
        }

        // All 8 shake peek styles & 8 sound mappings
        for (s in ShakePeekStyle.entries) {
            val seq = GlyphPatterns.shakePeekSequence(s, batteryPct = 64, tempC = 32f, holdMs = 2000L)
            assertTrue(seq.isNotEmpty())
            assertTrue(seq.last().levels.all { it == 0 })
        }
        for (m in SoundMapping.entries) {
            val frame = GlyphPatterns.soundMappingFrame(m, 0.7f, 0.4f, 0.8f, 0.5f, 0.3f, peakIdx = 1, timeSec = 0.5f)
            assertEquals(6, frame.size)
            assertTrue(frame.all { it in 0..GlyphMath.MAX_LEVEL })
        }
        assertTrue(GlyphPatterns.reverseShareCutoffSequence().last().levels.all { it == 0 })
        assertTrue(GlyphPatterns.completionBloomSequence().last().levels.all { it == 0 })
    }

    @Test
    fun rapidStartSwitchStopFiftyTimesLeavesZeroStuckLeds() {
        val owners = listOf(
            GlyphOwner.CHARGE,
            GlyphOwner.SOUND,
            GlyphOwner.COMPOSER,
            GlyphOwner.VOLUME,
            GlyphOwner.PREVIEW,
            GlyphOwner.CEILING_FINALE,
        )
        repeat(50) { i ->
            val owner = owners[i % owners.size]
            if (i % 3 == 0) {
                GlyphEngine.runExclusive(owner, "Spam $i", force = true) {
                    GlyphEngine.pushLiveFrame(owner, GlyphMath.full((i % 5) + 1), "Run $i")
                    delay(15L)
                }
            } else if (i % 3 == 1) {
                val frame = IntArray(6) { z -> if ((z + i) % 2 == 0) 5 else 1 }
                GlyphEngine.pushLiveFrame(owner, frame, "Live $i")
            } else {
                GlyphEngine.allOff()
            }
        }

        // Final guaranteed allOff() (mirroring service onDestroy)
        GlyphEngine.allOff()
        Thread.sleep(40)
        assertEquals(GlyphOwner.IDLE, GlyphEngine.owner.value)
        assertTrue("No LEDs may remain lit after allOff()", GlyphEngine.levels.value.all { it == 0 })
        assertTrue("No HW LEDs may remain lit after allOff()", GlyphEngine.hwLevels.value.all { it == 0 })
    }

    @Test
    fun malformedAndEdgeCaseJsonImportsNeverCrashAndValidateProperly() {
        // Empty / invalid / missing-zones / deeply nested / trailing garbage -> graceful null
        val invalidSlots = listOf(
            "",
            "   ",
            "{}",
            """{"name":"No Steps"}""",
            """{"steps":[]}""",
            """{"steps": "not-a-list"}""",
            """{broken json""",
            """{"steps":[[5,0,0,0,0,0]]} TRAILING_GARBAGE""",
            """{"name":"bad\u12","steps":[[1,0,0,0,0,0]]}""",
            "[".repeat(60) + "]".repeat(60),
        )
        for (bad in invalidSlots) {
            assertNull("Expected null for malformed slot JSON: $bad", ProfileCodec.decodeComposerSlot(bad))
        }

        // Empty or unrecognized config JSON rejected cleanly
        assertNull(ProfileCodec.decodeConfig(""))
        assertNull(ProfileCodec.decodeConfig("{}"))
        assertNull(ProfileCodec.decodeConfig("""{"unrelated": 42}"""))
        assertNull(ProfileCodec.decodeConfig("""{"schema":2} trailing"""))

        // Out-of-range brightness values in an otherwise valid Composer JSON clamp cleanly to 0..5
        val outOfRangeJson = """{"index":99,"name":"Overclock 4a","bpm":999,"steps":[[99,-5,4000,3,0,5]]}"""
        val decoded = ProfileCodec.decodeComposerSlot(outOfRangeJson)
        assertNotNull(decoded)
        assertEquals(5, decoded!!.index)
        assertEquals(240, decoded.bpm)
        assertEquals(listOf(5, 0, 5, 3, 0, 5), decoded.steps[0].toList())

        // Composer slot round-trip & step playback integrity
        val slot = ComposerSlot(
            index = 1,
            name = "Cyber Cascade",
            bpm = 160,
            steps = List(16) { col -> IntArray(6) { z -> if (z == col % 6) 5 else 0 } },
        )
        val roundTripped = ProfileCodec.decodeComposerSlot(ProfileCodec.encodeComposerSlot(slot))!!
        assertEquals(slot.name, roundTripped.name)
        assertEquals(slot.bpm, roundTripped.bpm)
        val steps = GlyphPatterns.composerSlotToSteps(roundTripped)
        assertTrue(steps.last().levels.all { it == 0 })
    }

    @Test
    fun batterySaverWarningStateTogglesAccurately() {
        GlyphEngine.setBatterySaverForTest(true)
        assertTrue(GlyphEngine.batterySaverActive.value)
        GlyphEngine.setBatterySaverForTest(false)
        assertFalse(GlyphEngine.batterySaverActive.value)
    }
}
