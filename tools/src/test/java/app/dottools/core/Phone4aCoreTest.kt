package app.dottools.core

import app.dottools.tools.ChromaSample
import app.dottools.tools.PowerTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phone4aCoreTest {
    @Test
    fun spectrumFftDetects440HzAndA4() {
        val pcm = SpectrumFft.sinePcm(freqHz = 440.0, sampleRate = 44_100, size = SpectrumFft.SIZE, amp = 0.8)
        val frame = SpectrumFft.analyze(pcm, sampleRate = 44_100, a4Hz = 440f)
        assertEquals(SpectrumFft.BANDS, frame.bands.size)
        assertTrue("Expected ~440 Hz, got ${frame.peakHz}", kotlin.math.abs(frame.peakHz - 440f) < 12f)
        assertEquals("A4", frame.peakNote)
    }

    @Test
    fun spectrumFftDetects1kHzAndPopulatesBands() {
        val pcm = SpectrumFft.sinePcm(freqHz = 1000.0, sampleRate = 44_100, size = SpectrumFft.SIZE, amp = 0.8)
        val frame = SpectrumFft.analyze(pcm, sampleRate = 44_100)
        assertTrue("Expected ~1000 Hz, got ${frame.peakHz}", kotlin.math.abs(frame.peakHz - 1000f) < 15f)
        assertTrue("At least one band should be strongly energized", frame.bands.max() > 0.7f)
    }

    @Test
    fun powerWattsFormulaIsAccurate() {
        // 4,000 mV * 2,500,000 uA (2.5 A) = 10.0 W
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
}
