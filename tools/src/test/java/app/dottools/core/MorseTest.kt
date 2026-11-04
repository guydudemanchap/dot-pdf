package app.dottools.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MorseTest {
    @Test fun encodes() {
        assertEquals("... --- ...", Morse.encode("sos"))
        assertEquals(".... . .-.. .--. / -- .", Morse.encode("Help  me"))
        assertEquals("", Morse.encode("   "))
        assertEquals("--- -.-", Morse.encode("ok ✓"))
    }

    @Test fun normalizes() {
        assertEquals("HI THERE", Morse.normalize("  hi\n\tthere  "))
        assertEquals("A B", Morse.normalize("a ★ b"))
    }

    @Test fun parisIsFiftyUnits() {
        // The standard word: PARIS followed by a word gap is exactly 50 units.
        val u = 100L
        val total = Morse.timeline("PARIS", u).sumOf { it.ms }
        assertEquals(50 * u, total)
    }

    @Test fun gapsFollowTheStandard() {
        val u = 10L
        val e = Morse.timeline("EE", u)
        // E (on 1), letter gap (off 3), E (on 1), trailing word gap (off 7).
        assertEquals(listOf(Step(true, 10, 0), Step(false, 30, 0), Step(true, 10, 1), Step(false, 70, 1)), e)
        val words = Morse.timeline("E E", u)
        assertEquals(listOf(Step(true, 10, 0), Step(false, 70, 0), Step(true, 10, 2), Step(false, 70, 2)), words)
    }

    @Test fun neverTwoOffStepsInARow() {
        for (text in listOf("SOS", "a  b", "hello world", "x")) {
            val t = Morse.timeline(text, 50)
            for (i in 1 until t.size) assertTrue("$text at $i", t[i].on || t[i - 1].on)
            assertTrue(t.first().on && !t.last().on)
        }
    }

    @Test fun signalsArePlayable() {
        for (s in Signal.entries) {
            val steps = s.steps()
            assertTrue(s.name, steps.isNotEmpty() && steps.any { it.on } && steps.all { it.ms > 0 })
        }
        // Alpine distress: six flashes in the first minute, then a minute dark.
        val alpine = Signal.ALPINE.steps()
        assertEquals(6, alpine.count { it.on })
        assertEquals(120_000L, alpine.sumOf { it.ms })
    }

    @Test fun speed() {
        assertEquals(100L, Morse.unitMs(12))
        assertEquals(150L, Morse.unitMs(8))
    }
}
