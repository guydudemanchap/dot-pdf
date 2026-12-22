package app.dottools.core

import app.dottools.data.QuickAction
import app.dottools.data.QuickSlot
import app.dottools.data.ShelfOpenMode
import app.dottools.data.Side
import app.dottools.data.Thickness
import app.dottools.data.ToolId
import app.dottools.data.migratePanelConfig
import app.dottools.engine.SignalAudio
import app.dottools.tools.ChromaSample
import app.dottools.tools.FluxGrid
import app.dottools.tools.PowerTelemetry
import app.dottools.tools.ProtractorMath
import app.dottools.tools.SpeedMath
import app.dottools.tools.SpeedUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

class Phone4aCoreTest {
    @Test
    fun spectrumFftDetects440HzAndA4() {
        val pcm = SpectrumFft.sinePcm(freqHz = 440.0, sampleRate = 44_100, size = SpectrumFft.SIZE, amp = 0.8)
        val frame = SpectrumFft.analyze(pcm, sampleRate = 44_100, a4Hz = 440f)
        assertEquals(SpectrumFft.BANDS, frame.bands.size)
        assertTrue("Expected ~440 Hz, got ${frame.peakHz}", abs(frame.peakHz - 440f) < 12f)
        assertEquals("A4", frame.peakNote)
    }

    @Test
    fun spectrumFftDetects1kHzAndPopulatesBands() {
        val pcm = SpectrumFft.sinePcm(freqHz = 1000.0, sampleRate = 44_100, size = SpectrumFft.SIZE, amp = 0.8)
        val frame = SpectrumFft.analyze(pcm, sampleRate = 44_100)
        assertTrue("Expected ~1000 Hz, got ${frame.peakHz}", abs(frame.peakHz - 1000f) < 15f)
        assertTrue("At least one band should be strongly energized", frame.bands.max() > 0.7f)
    }

    @Test
    fun powerWattsFormulaIsAccurate() {
        val watts = PowerTelemetry.computeWatts(voltageMv = 4000, currentUa = 2_500_000)
        assertEquals(10.0f, watts, 0.01f)
    }

    @Test
    fun chromaSampleComputesHexHslAndCct() {
        val nothingRed = ChromaSample(0xD7, 0x19, 0x21)
        assertEquals("#D71921", nothingRed.hex)
        val (h, s, l) = nothingRed.hsl
        assertTrue("Expected red hue near 357 deg, got $h", h >= 350 || h <= 10)
        assertTrue("Expected high saturation, got $s", s >= 75)
        assertTrue("Expected mid lightness, got $l", l in 40..55)
        val white = ChromaSample(255, 255, 255)
        assertEquals("#FFFFFF", white.hex)
        assertTrue("Expected daylight CCT around 6500K, got ${white.cctKelvin}", white.cctKelvin in 5500..7500)
    }

    @Test
    fun quickSlotRoundTripsToolsAndActions() {
        val slots = listOf(
            QuickSlot.Tool(ToolId.TORCH),
            QuickSlot.Tool(ToolId.PING),
            QuickSlot.Tool(ToolId.SPEED),
            QuickSlot.Action(QuickAction.SCAN),
            QuickSlot.Action(QuickAction.BUZZER),
            QuickSlot.Action(QuickAction.GLYPH),
        )
        for (slot in slots) {
            val encoded = slot.encode()
            val decoded = QuickSlot.decode(encoded)
            assertEquals("Round-trip failed for $encoded", slot, decoded)
        }
        assertNull(QuickSlot.decode("X:UNKNOWN"))
        assertNull(QuickSlot.decode("T:NONEXISTENT"))
        assertEquals(4, QuickSlot.defaults.size)
    }

    @Test
    fun panelConfigMigratesAcrossVersionsAndRecoversCorruptPrefs() {
        // v0 -> v3 appends roundTwo tools and CONVERTER to tall while preserving user order
        val v0 = migratePanelConfig(
            version = 0,
            toolsRaw = "COMPASS,TORCH",
            tallRaw = "RULER",
            openModeRaw = null,
            quickSlotsRaw = null,
        )
        assertTrue(v0.tools.startsWithPrefix(listOf(ToolId.COMPASS, ToolId.TORCH)))
        assertTrue(ToolId.roundTwo.all { it in v0.tools })
        assertTrue(ToolId.CONVERTER in v0.tall && ToolId.RULER in v0.tall)
        assertEquals(ShelfOpenMode.SMART_PULL, v0.openMode)
        assertEquals(QuickSlot.defaults, v0.quickSlots)
        assertFalse(v0.layoutLocked)

        // v1 -> v3 behaves identically to pre-v2 migration
        val v1 = migratePanelConfig(version = 1, toolsRaw = "LEVEL,GPS", tallRaw = "")
        assertTrue(ToolId.TIMER in v1.tools && ToolId.CONVERTER in v1.tall)

        // v2 -> v3 preserves exact saved tools without re-appending removed roundTwo tools
        val v2 = migratePanelConfig(
            version = 2,
            toolsRaw = "TORCH,SPEED",
            tallRaw = "RULER",
            openModeRaw = "COMPACT",
            quickSlotsRaw = "T:TORCH,A:SCAN,T:SPEED",
            layoutLocked = true,
        )
        assertEquals(listOf(ToolId.TORCH, ToolId.SPEED), v2.tools)
        assertEquals(setOf(ToolId.RULER), v2.tall)
        assertEquals(ShelfOpenMode.COMPACT, v2.openMode)
        assertEquals(
            listOf(QuickSlot.Tool(ToolId.TORCH), QuickSlot.Action(QuickAction.SCAN), QuickSlot.Tool(ToolId.SPEED)),
            v2.quickSlots,
        )
        assertTrue(v2.layoutLocked)

        // Corrupt / garbage / NaN prefs recover cleanly without throwing
        val corrupt = migratePanelConfig(
            version = 3,
            sideRaw = "UPSIDE_DOWN",
            handleY = Float.NaN,
            handleLength = 9999,
            thicknessRaw = "MEGA",
            idleAlpha = Float.POSITIVE_INFINITY,
            width = -50,
            height = 10_000,
            toolsRaw = "BROKEN,INVALID",
            lastToolRaw = "NOPE",
            tallRaw = "GARBAGE",
            openModeRaw = "PORTAL",
            quickSlotsRaw = "T:TORCH", // only 1 slot (< 2) -> falls back to defaults
        )
        assertEquals(Side.RIGHT, corrupt.side)
        assertEquals(Thickness.REGULAR, corrupt.thickness)
        assertEquals(ShelfOpenMode.SMART_PULL, corrupt.openMode)
        assertEquals(QuickSlot.defaults, corrupt.quickSlots)
        assertEquals(ToolId.defaultPanel, corrupt.tools)
        assertTrue(corrupt.handleY in 0.05f..0.95f)
        assertTrue(corrupt.handleLength in 60..200)
        assertTrue(corrupt.width in 220..420)
        assertTrue(corrupt.height in 260..640)
    }

    @Test
    fun chamberKnockSecretsRemainBackwardCompatible() {
        val binder = object : Binder {
            private val key = ByteArray(32) { (it * 19 + 7).toByte() }
            override fun mac(data: ByteArray): ByteArray =
                Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
        }
        val f = File.createTempFile("knock-compat", ".slots").apply { deleteOnExit(); delete() }
        val ring = Keyring(f, binder, iterations = 500)

        // Default pre-speed knock (phrase + brightness) and speed-bound custom knock both work
        val legacySecret = Keyring.secret(Morse.normalize("  HE IS ALIVE "), 3)
        val created = ring.create(legacySecret)
        assertNotNull(ring.open(Keyring.secret("HE IS ALIVE", 3)))
        assertNull(ring.open(Keyring.secret("HE IS ALIVE", 2)))

        // Custom knock override (new phrase + brightness + custom WPM) rewraps cleanly
        val customSecret = Keyring.secret(Morse.normalize("CUSTOM KNOCK"), 5, 14)
        ring.rewrap(created, customSecret)
        assertNull(ring.open(legacySecret))
        assertArrayEquals(created.master, ring.open(Keyring.secret("CUSTOM KNOCK", 5, 14))!!.master)
        assertNull(ring.open(Keyring.secret("CUSTOM KNOCK", 5, 8)))
        f.delete()
    }

    @Test
    fun morseSosAndWestBengalConverterUnitsAreExact() {
        // International SOS: 3 dots + 3 dashes + 3 dots = 9 flashes, alternating on/off
        val sos = Signal.SOS.steps()
        assertEquals(9, sos.count { it.on })
        assertTrue(sos.first().on && !sos.last().on)
        for (i in 1 until sos.size) {
            assertTrue("Consecutive off steps at $i", sos[i].on || sos[i - 1].on)
        }

        // West Bengal / Indian units exact identities
        val bigha = Units.byId("bigha")!!
        val katha = Units.byId("katha")!!
        val chhatak = Units.byId("chhatak")!!
        val sqft = Units.byId("sqft")!!
        val decimal = Units.byId("decimal")!!
        val tola = Units.byId("tola")!!
        val gram = Units.byId("g")!!
        val quintal = Units.byId("quintal")!!
        val kg = Units.byId("kg")!!
        val lakh = Units.byId("lakh")!!
        val crore = Units.byId("crore")!!

        assertEquals(20.0, Units.convert(1.0, bigha, katha), 1e-6)
        assertEquals(16.0, Units.convert(1.0, katha, chhatak), 1e-6)
        assertEquals(720.0, Units.convert(1.0, katha, sqft), 1e-6)
        assertEquals(435.6, Units.convert(1.0, decimal, sqft), 1e-6)
        assertEquals(11.6638038, Units.convert(1.0, tola, gram), 1e-6)
        assertEquals(100.0, Units.convert(1.0, quintal, kg), 1e-6)
        assertEquals(100.0, Units.convert(1.0, crore, lakh), 1e-6)
    }

    @Test
    fun protractorMathComputesInteriorAngleAndGrade() {
        assertEquals(90f, ProtractorMath.interiorAngle(0f, 90f), 0.01f)
        assertEquals(120f, ProtractorMath.interiorAngle(-150f, -30f), 0.01f)
        assertEquals(20f, ProtractorMath.interiorAngle(350f, 10f), 0.01f)
        assertEquals(180f, ProtractorMath.interiorAngle(0f, 180f), 0.01f)

        val (pct45, ratio45) = ProtractorMath.gradeAndRatio(45f)
        assertEquals("100.0%", pct45)
        assertEquals("1:1.0", ratio45)

        val (pct0, ratio0) = ProtractorMath.gradeAndRatio(0f)
        assertEquals("0.0%", pct0)
        assertEquals("FLAT", ratio0)

        val (pct90, ratio90) = ProtractorMath.gradeAndRatio(90f)
        assertEquals("∞%", pct90)
        assertEquals("PLUMB", ratio90)
    }

    @Test
    fun rescueChordSampleIsBoundedAndEnergized() {
        var maxAbs = 0.0
        var p1 = 0.0
        var p2 = 0.0
        var p3 = 0.0
        var trill = 0.0
        val sr = 44_100.0
        for (i in 0 until 2048) {
            p1 = (p1 + 2780.0 / sr) % 1.0
            p2 = (p2 + 3140.0 / sr) % 1.0
            p3 = (p3 + 3620.0 / sr) % 1.0
            trill = (trill + 36.0 / sr) % 1.0
            val s = SignalAudio.rescueChordSample(p1, p2, p3, trill)
            assertTrue("Sample out of bounds: $s", s in -0.967..0.967)
            if (abs(s) > maxAbs) maxAbs = abs(s)
        }
        assertTrue("Expected high RMS saturation peak > 0.85, got $maxAbs", maxAbs > 0.85)
    }

    @Test
    fun fluxGridPaintsMovesAndResets() {
        val grid = FluxGrid(cols = 24, rows = 24)
        assertEquals(0.5f, grid.cx, 0.001f)
        assertEquals(0.5f, grid.cy, 0.001f)

        val heat = grid.paint(deltaUt = 95f, acVariance = 10f)
        assertTrue("Expected high heat > 0.8, got $heat", heat > 0.8f)
        assertTrue("Center cluster should be energized", grid.cells.max() > 0.5f)
        assertTrue("AC layer should be energized", grid.acCells.max() > 0.5f)

        repeat(20) { grid.stepMotion(ax = 2.0f, ay = 0.8f, gx = -0.3f, gy = -0.8f, dtSec = 0.02f) }
        assertTrue("Cursor should move right of center, got ${grid.cx}", grid.cx > 0.55f)
        assertTrue("Cursor stays clamped inside [0.04, 0.96]", grid.cx in 0.04f..0.96f && grid.cy in 0.04f..0.96f)

        grid.reset()
        assertEquals(0.5f, grid.cx, 0.001f)
        assertEquals(0.5f, grid.cy, 0.001f)
        assertEquals(0f, grid.cells.max(), 0.0001f)
    }

    @Test
    fun speedMathGpsFilterAndDopplerRadar() {
        assertEquals(0f, SpeedMath.filterGpsMps(0.25f, hasSpeed = true, accuracyM = 5f), 0.0001f)
        assertEquals(0f, SpeedMath.filterGpsMps(10f, hasSpeed = true, accuracyM = 48f), 0.0001f)
        assertEquals(10f, SpeedMath.filterGpsMps(10f, hasSpeed = true, accuracyM = 6f), 0.0001f)
        assertEquals(36f, SpeedMath.convert(10f, SpeedUnit.KMH), 0.05f)
        assertEquals(22.37f, SpeedMath.convert(10f, SpeedUnit.MPH), 0.05f)

        val sr = 44_100
        val n = 2048
        val fApproach = SpeedMath.CARRIER_HZ + (2.0 * 1.5 * SpeedMath.CARRIER_HZ / SpeedMath.SPEED_OF_SOUND_MPS)
        val pcmApproach = ShortArray(n) { i ->
            val carrier = 0.25 * kotlin.math.sin(2.0 * Math.PI * SpeedMath.CARRIER_HZ * i / sr)
            val echo = 0.55 * kotlin.math.sin(2.0 * Math.PI * fApproach * i / sr)
            ((carrier + echo) * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
        val estApproach = SpeedMath.estimateDopplerMps(pcmApproach, sr)
        assertTrue("Expected approaching ~+1.5 m/s, got $estApproach", abs(estApproach - 1.5) < 0.22)

        val fRecede = SpeedMath.CARRIER_HZ - (2.0 * 2.0 * SpeedMath.CARRIER_HZ / SpeedMath.SPEED_OF_SOUND_MPS)
        val pcmRecede = ShortArray(n) { i ->
            val carrier = 0.25 * kotlin.math.sin(2.0 * Math.PI * SpeedMath.CARRIER_HZ * i / sr)
            val echo = 0.55 * kotlin.math.sin(2.0 * Math.PI * fRecede * i / sr)
            ((carrier + echo) * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
        val estRecede = SpeedMath.estimateDopplerMps(pcmRecede, sr)
        assertTrue("Expected receding ~-2.0 m/s, got $estRecede", abs(estRecede - (-2.0)) < 0.22)
    }

    private fun <T> List<T>.startsWithPrefix(prefix: List<T>): Boolean =
        size >= prefix.size && subList(0, prefix.size) == prefix
}


