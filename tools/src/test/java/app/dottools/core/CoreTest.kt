package app.dottools.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sin
import kotlin.random.Random

class PitchTest {
    private val sr = 44_100
    private val detector = PitchDetector(sr)

    private fun cents(a: Double, b: Double) = 1200.0 * ln(a / b) / ln(2.0)

    private fun tone(f: Double, harmonics: DoubleArray = doubleArrayOf(1.0), noise: Double = 0.0, phase: Double = 0.3): FloatArray {
        val rnd = Random(7)
        return FloatArray(detector.frameSize) { i ->
            val t = i.toDouble() / sr
            var v = 0.0
            for (h in harmonics.indices) v += harmonics[h] * sin(2 * PI * f * (h + 1) * t + phase * (h + 1))
            (v * 0.4 + (rnd.nextDouble() - 0.5) * 2 * noise).toFloat()
        }
    }

    @Test fun pureTonesAcrossTheRange() {
        for (f in doubleArrayOf(41.2, 55.0, 82.41, 110.0, 146.83, 196.0, 246.94, 329.63, 440.0, 659.25, 880.0, 1318.5)) {
            val r = detector.detect(tone(f))
            assertNotNull("no pitch for $f Hz", r)
            val c = cents(r!!.frequency, f)
            assertTrue("$f Hz read as ${r.frequency} ($c cents)", abs(c) < 1.0)
        }
    }

    @Test fun guitarLikeToneWithWeakFundamental() {
        // A low E string: the fundamental is quieter than its overtones.
        val h = doubleArrayOf(0.35, 1.0, 0.8, 0.6, 0.4, 0.3, 0.2, 0.1)
        for (f in doubleArrayOf(82.41, 110.0, 146.83)) {
            val r = detector.detect(tone(f, h))
            assertNotNull(r)
            val c = cents(r!!.frequency, f)
            assertTrue("$f Hz with overtones read as ${r.frequency} ($c cents)", abs(c) < 2.0)
        }
    }

    @Test fun noisyToneStillReadsWithinTwoCents() {
        val f = 196.0
        val r = detector.detect(tone(f, doubleArrayOf(1.0, 0.5, 0.25), noise = 0.04))
        assertNotNull(r)
        assertTrue(abs(cents(r!!.frequency, f)) < 2.0)
    }

    @Test fun silenceAndNoiseGiveNothing() {
        assertNull(detector.detect(FloatArray(detector.frameSize)))
        val rnd = Random(3)
        val noise = FloatArray(detector.frameSize) { ((rnd.nextDouble() - 0.5) * 0.5).toFloat() }
        assertNull(detector.detect(noise))
    }

    @Test fun pluckedStringAsItDecays() {
        // Karplus–Strong: a delay line with an averaging filter, like a real plucked string.
        for (n in intArrayOf(534, 400, 299, 224, 178, 133)) {
            // y[i] = g·(y[i−N] + y[i−N+1]) / 2 → loop delay N − 0.5 samples.
            val expected = sr / (n - 0.5)
            val rnd = Random(n)
            val line = DoubleArray(n) { rnd.nextDouble() * 2 - 1 }
            val total = sr * 2
            val out = FloatArray(total)
            var idx = 0
            for (i in 0 until total) {
                val a = line[idx]
                val b = line[(idx + 1) % n]
                val v = 0.996 * 0.5 * (a + b)
                out[i] = (a * 0.5).toFloat()
                line[idx] = v
                idx = (idx + 1) % n
            }
            // During the first ~50 ms of the attack a few cents is normal; once ringing it must be tight.
            for ((start, limit) in listOf(2_000 to 5.0, 20_000 to 1.5, 60_000 to 1.5)) {
                val frame = out.copyOfRange(start, start + detector.frameSize)
                val r = detector.detect(frame) ?: continue
                val c = cents(r.frequency, expected)
                println("      pluck ${"%.2f".format(expected)} Hz at $start: ${"%+.2f".format(c)} cents")
                assertTrue("pluck ${"%.2f".format(expected)} Hz at $start read ${r.frequency} ($c cents)", abs(c) < limit)
            }
        }
    }

    @Test fun fastEnoughForFortyFramesASecond() {
        val frame = tone(110.0, doubleArrayOf(0.4, 1.0, 0.7, 0.5))
        repeat(50) { detector.detect(frame) }
        val t0 = System.nanoTime()
        repeat(200) { detector.detect(frame) }
        val perFrameMs = (System.nanoTime() - t0) / 200 / 1e6
        assertTrue("took $perFrameMs ms per frame", perFrameMs < 5.0)
    }

    @Test fun shortFrameIsRejected() {
        assertNull(detector.detect(FloatArray(100)))
    }

    @Test fun noteNames() {
        val a = Notes.nearest(440.0, 440.0)
        assertEquals("A", a.name)
        assertEquals(4, a.octave)
        assertEquals(0.0, a.cents, 1e-9)
        val e = Notes.nearest(82.41, 440.0)
        assertEquals("E", e.name)
        assertEquals(2, e.octave)
        val cs = Notes.nearest(277.18, 440.0)
        assertEquals("C♯", cs.name)
        assertEquals(4, cs.octave)
        val sharp = Notes.nearest(445.0, 440.0)
        assertTrue(sharp.cents > 19 && sharp.cents < 20)
        val low = Notes.nearest(16.35, 440.0)
        assertEquals("C", low.name)
        assertEquals(0, low.octave)
    }

    @Test fun guitarStringPicksTheClosest() {
        val s = Notes.nearestString(108.0, 440.0, Instrument.GUITAR.strings)!!
        assertEquals("A", s.name)
        assertEquals(2, s.octave)
        assertTrue(s.cents < 0)
    }

    @Test fun smootherIgnoresOneWrongFrame() {
        val sm = PitchSmoother()
        repeat(4) { sm.push(220.0) }
        val out = sm.push(440.0)!!
        assertEquals(220.0, out, 0.01)
        repeat(20) { sm.push(null) }
        assertNull(sm.push(null))
    }

    @Test fun fftRoundTrip() {
        val fft = Fft(64)
        val re = DoubleArray(64) { sin(it * 0.3) + it * 0.01 }
        val im = DoubleArray(64)
        val copy = re.copyOf()
        fft.transform(re, im)
        fft.transform(re, im, inverse = true)
        for (i in 0 until 64) assertEquals(copy[i], re[i], 1e-9)
    }
}

class UnitsTest {
    private fun u(id: String) = Units.byId(id)!!

    @Test fun lengths() {
        assertEquals(2.54, Units.convert(1.0, u("in"), u("cm")), 1e-12)
        assertEquals(1609.344, Units.convert(1.0, u("mi"), u("m")), 1e-9)
        assertEquals(12.0, Units.convert(1.0, u("ft"), u("in")), 1e-12)
    }

    @Test fun bengalLand() {
        assertEquals(20.0, Units.convert(1.0, u("bigha"), u("katha")), 1e-9)
        assertEquals(16.0, Units.convert(1.0, u("katha"), u("chhatak")), 1e-9)
        assertEquals(720.0, Units.convert(1.0, u("katha"), u("sqft")), 1e-9)
        assertEquals(100.0, Units.convert(1.0, u("acre"), u("decimal")), 1e-9)
        assertEquals(33.0579, Units.convert(1.0, u("bigha"), u("decimal")), 1e-3)
        assertEquals(1337.803776, Units.convert(1.0, u("bigha"), u("sqm")), 1e-6)
    }

    @Test fun temperatures() {
        assertEquals(212.0, Units.convert(100.0, u("c"), u("f")), 1e-9)
        assertEquals(-40.0, Units.convert(-40.0, u("f"), u("c")), 1e-9)
        assertEquals(273.15, Units.convert(0.0, u("c"), u("k")), 1e-9)
        assertEquals(98.6, Units.convert(37.0, u("c"), u("f")), 1e-9)
    }

    @Test fun indianNumbers() {
        assertEquals(10.0, Units.convert(1.0, u("crore"), u("million")), 1e-12)
        assertEquals(100.0, Units.convert(1.0, u("crore"), u("lakh")), 1e-12)
        assertEquals(1e7, Units.convert(1.0, u("crore"), u("one")), 1e-6)
    }

    @Test fun weightsAndOthers() {
        assertEquals(0.45359237, Units.convert(1.0, u("lb"), u("kg")), 1e-12)
        assertEquals(11.6638038, Units.convert(1.0, u("tola"), u("g")), 1e-9)
        assertEquals(100.0, Units.convert(360.0, u("kmh"), u("ms")), 1e-9)
        assertEquals(3.785411784, Units.convert(1.0, u("gal"), u("l")), 1e-12)
    }

    @Test fun everyUnitRoundTrips() {
        for (q in Quantity.entries) {
            val list = Units.of(q)
            assertTrue(list.isNotEmpty())
            for (a in list) for (b in list) {
                val back = Units.convert(Units.convert(123.456, a, b), b, a)
                assertEquals("${a.id}->${b.id}", 123.456, back, 1e-6)
            }
            assertEquals(q, Units.default(q).quantity)
        }
        assertEquals(Units.all.size, Units.all.map { it.id }.toSet().size)
    }

    @Test fun formatting() {
        assertEquals("0", NumberText.format(0.0))
        assertEquals("0", NumberText.format(-0.0))
        assertEquals("12,345,678", NumberText.format(12_345_678.0))
        assertEquals("1,234,567.9", NumberText.format(1_234_567.891, significant = 8))
        assertEquals("25,000,000,000", NumberText.format(2.5e10))
        assertEquals("1,23,45,678", NumberText.format(12_345_678.0, indian = true))
        assertEquals("2,50,00,000", NumberText.format(25_000_000.0, indian = true))
        assertEquals("1,000", NumberText.format(1000.0, indian = true))
        assertEquals("999", NumberText.format(999.0))
        assertEquals("3.141593", NumberText.format(PI))
        assertEquals("-1,234.5", NumberText.format(-1234.5))
        assertEquals("0.0001234", NumberText.format(0.0001234))
        assertEquals("1.235e-7", NumberText.format(1.2345e-7))
        assertEquals("1.5e15", NumberText.format(1.5e15))
        assertEquals("—", NumberText.format(Double.NaN))
        assertEquals("33.05785", NumberText.format(Units.convert(1.0, u("bigha"), u("decimal"))))
    }

    @Test fun feetAndInches() {
        assertEquals("5′ 7.0″", NumberText.feetInches(1.7018))
        assertEquals("6′ 0.0″", NumberText.feetInches(1.8288))
        assertEquals("0′ 0.0″", NumberText.feetInches(0.0))
        assertEquals("5′ 11.9″", NumberText.feetInches(1.826))
    }

    @Test fun keypadEntry() {
        var e = Entry()
        assertEquals("0", e.text)
        e = e.digit('0')
        assertEquals("0", e.text)
        e = e.digit('5').dot().digit('2').digit('0')
        assertEquals("5.20", e.text)
        assertEquals(5.2, e.value, 1e-12)
        e = e.dot()
        assertEquals("5.20", e.text)
        e = e.negate()
        assertEquals("-5.20", e.text)
        e = e.back().back().back().back()
        assertEquals("0", e.text)
        var big = Entry()
        repeat(20) { big = big.digit('9') }
        assertEquals(Entry.MAX_DIGITS, big.text.length)
        assertEquals("0", Entry().negate().negate().text.let { if (it == "-0") "0" else it }.let { Entry(it).back().text })
        assertEquals("12.5", Entry.of(12.5).text)
        assertEquals("100000000", Entry.of(1e8).text)
        assertEquals("0", Entry.of(-0.0).text)
    }
}

class BeatsTest {
    private val sr = 44_100

    private fun collect(clock: BeatClock, frames: Long, block: Int): List<Pair<Long, Tick>> {
        val out = ArrayList<Pair<Long, Tick>>()
        var pos = 0L
        while (pos < frames) {
            clock.ticksIn(pos, block) { off, tick, _ -> out.add((pos + off) to tick) }
            pos += block
        }
        return out.filter { it.first < frames }
    }

    @Test fun ticksLandOnExactFrames() {
        val c = BeatClock(sr)
        c.start(0, 120.0, 4, 1)
        val ticks = collect(c, sr * 4L, 512)
        assertEquals(8, ticks.size)
        for ((i, t) in ticks.withIndex()) assertEquals(i * 22_050L, t.first)
        assertEquals(Tick.ACCENT, ticks[0].second)
        assertEquals(Tick.BEAT, ticks[1].second)
        assertEquals(Tick.ACCENT, ticks[4].second)
    }

    @Test fun blockSizeDoesNotChangeTiming() {
        val a = BeatClock(sr).apply { start(0, 97.0, 3, 2) }
        val b = BeatClock(sr).apply { start(0, 97.0, 3, 2) }
        assertEquals(collect(a, sr * 10L, 256), collect(b, sr * 10L, 1999))
    }

    @Test fun noDriftOverAnHour() {
        val c = BeatClock(sr)
        c.start(0, 61.0, 4, 1)
        val interval = sr * 60.0 / 61.0
        val ticks = collect(c, sr * 3600L, 4096)
        val last = ticks.last()
        val expected = (ticks.size - 1) * interval
        assertTrue(abs(last.first - expected) <= 1.0)
    }

    @Test fun subdivisionsAndSingleBeatBars() {
        val c = BeatClock(sr)
        c.start(0, 60.0, 1, 3)
        val ticks = collect(c, sr * 2L, 300)
        assertEquals(6, ticks.size)
        assertEquals(listOf(Tick.BEAT, Tick.SUB, Tick.SUB, Tick.BEAT, Tick.SUB, Tick.SUB), ticks.map { it.second })
    }

    @Test fun tempoChangeKeepsPhase() {
        val c = BeatClock(sr)
        c.start(0, 60.0, 4, 1)
        val first = ArrayList<Long>()
        c.ticksIn(0, sr / 2) { off, _, _ -> first.add(off.toLong()) }
        assertEquals(listOf(0L), first)
        c.retempo(120.0, sr / 2L)
        val next = ArrayList<Long>()
        c.ticksIn(sr / 2L, sr) { off, _, _ -> next.add(sr / 2L + off) }
        // Last tick at 0, new interval 0.5 s: next ticks at 0.5 s and 1.0 s.
        assertEquals(listOf(sr / 2L, sr.toLong()), next)
    }

    @Test fun newMeterStartsOnTheNextBeat() {
        val c = BeatClock(sr)
        c.start(0, 60.0, 4, 2)
        val seen = ArrayList<Pair<Long, Tick>>()
        c.ticksIn(0, sr / 4) { off, t, _ -> seen.add(off.toLong() to t) }
        c.repattern(3, 1)
        c.ticksIn(sr / 4L, sr * 3) { off, t, _ -> seen.add(sr / 4L + off to t) }
        // 0: accent, 0.5 s sub skipped, next beat at 1 s starts the new bar.
        assertEquals(sr.toLong(), seen[1].first)
        assertEquals(Tick.ACCENT, seen[1].second)
    }

    @Test fun tapTempo() {
        val t = TapTempo()
        assertNull(t.tap(1000))
        assertEquals(120.0, t.tap(1500)!!, 1e-9)
        assertEquals(120.0, t.tap(2000)!!, 1e-9)
        assertNull(t.tap(6000))
        assertEquals(60.0, t.tap(7000)!!, 1e-9)
    }

    @Test fun clicksAreCleanAndBounded() {
        for (s in ClickSound.entries) for (k in Tick.entries) {
            val c = ClickSynth.render(s, k, sr)
            assertTrue(c.isNotEmpty())
            assertTrue(c.all { !it.isNaN() && abs(it) <= 0.91f })
            assertTrue("starts quiet", abs(c[0]) < 0.02f)
            assertTrue("ends at zero", abs(c.last()) < 0.001f)
        }
        assertTrue(ClickSynth.render(ClickSound.SILENT, Tick.ACCENT, sr).all { it == 0f })
    }

    @Test fun tempoNames() {
        assertEquals("Allegro", BeatClock.tempoName(120))
        assertEquals("Andante", BeatClock.tempoName(90))
        assertEquals("Grave", BeatClock.tempoName(20))
        assertEquals("Prestissimo", BeatClock.tempoName(300))
    }
}

class TimeTextTest {
    @Test fun stopwatch() {
        assertEquals("01:23" to ".45", TimeText.stopwatch(83_456))
        assertEquals("00:00" to ".00", TimeText.stopwatch(0))
        assertEquals("1:02:03" to ".4", TimeText.stopwatch(3_723_456))
        assertEquals("00:00" to ".00", TimeText.stopwatch(-5))
    }

    @Test fun countdownRoundsUp() {
        assertEquals("05:00", TimeText.countdown(299_100))
        assertEquals("00:01", TimeText.countdown(1))
        assertEquals("00:00", TimeText.countdown(0))
        assertEquals("1:00:00", TimeText.countdown(3_600_000))
    }

    @Test fun shortText() {
        assertEquals("5 min", TimeText.short(300_000))
        assertEquals("1 h 30 min", TimeText.short(5_400_000))
        assertEquals("45 s", TimeText.short(45_000))
        assertEquals("2 min 5 s", TimeText.short(125_000))
    }

    @Test fun laps() {
        assertNull(TimeText.lapExtremes(listOf(1000)))
        assertEquals(1 to 2, TimeText.lapExtremes(listOf(1000, 900, 1200)))
        assertNull(TimeText.lapExtremes(listOf(1000, 1000)))
    }
}
