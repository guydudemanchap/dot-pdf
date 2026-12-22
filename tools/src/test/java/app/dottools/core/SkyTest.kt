package app.dottools.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

class SkyTest {
    private fun utc(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(y, mo - 1, d, h, mi, 0)
        }.timeInMillis

    private fun assertNear(label: String, expected: Long, actual: Long?, minutes: Int) {
        assertNotNull(label, actual)
        val off = abs(actual!! - expected) / 60_000.0
        assertTrue("$label is ${"%.1f".format(off)} min from the published time", off <= minutes)
    }

    @Test fun theSunTiltsAsTheAlmanacSays() {
        assertEquals(23.44, Sky.sunDeclination(utc(2024, 6, 20, 20, 51)), 0.02)
        assertEquals(-23.44, Sky.sunDeclination(utc(2024, 12, 21, 9, 20)), 0.02)
        assertEquals(0.0, Sky.sunDeclination(utc(2024, 3, 20, 3, 6)), 0.02)
    }

    @Test fun londonAtMidsummer() {
        // Published for London, 21 June 2024: sunrise 04:43 BST, sunset 21:21 BST.
        val day = Sky.sunDay(utc(2024, 6, 20, 23, 0), 51.5074, -0.1278)
        assertNear("sunrise", utc(2024, 6, 21, 3, 43), day.rise, 2)
        assertNear("sunset", utc(2024, 6, 21, 20, 21), day.set, 2)
        assertTrue(day.firstLight!! < day.rise!! && day.lastLight!! > day.set!!)
        assertTrue(day.path.size > 80)
    }

    @Test fun onTheEquatorAtTheEquinox() {
        val day = Sky.sunDay(utc(2024, 3, 20), 0.0, 0.0)
        assertNear("sunrise", utc(2024, 3, 20, 6, 4), day.rise, 3)
        assertNear("sunset", utc(2024, 3, 20, 18, 11), day.set, 3)
        // Rises due east, sets due west, passes nearly overhead.
        assertEquals(90.0, Sky.sunAt(day.rise!!, 0.0, 0.0).azimuth, 1.0)
        assertEquals(270.0, Sky.sunAt(day.set!!, 0.0, 0.0).azimuth, 1.0)
        assertTrue(day.path.maxOf { it.altitude } > 88.0)
    }

    @Test fun middayInTheNorthIsDueSouth() {
        // Kolkata, 10 November 2026: local solar noon is near 05:51 UTC.
        val noon = (utc(2026, 11, 10, 5, 0)..utc(2026, 11, 10, 7, 0) step 60_000L)
            .maxByOrNull { Sky.sunAt(it, 22.57, 88.36).altitude }!!
        val s = Sky.sunAt(noon, 22.57, 88.36)
        assertEquals(180.0, s.azimuth, 1.0)
        assertEquals(90.0 - 22.57 + Sky.sunDeclination(noon), s.altitude, 0.1)
    }

    @Test fun noSunriseInThePolarNight() {
        val day = Sky.sunDay(utc(2024, 12, 21), 78.22, 15.65)
        assertNull(day.rise)
        assertNull(day.set)
        assertTrue(day.path.isEmpty())
    }

    @Test fun theMoonIsFullAndNewOnTheRightDays() {
        // Published: new moon 6 June 2024 12:38 UTC, full moon 22 June 2024 01:08 UTC.
        assertTrue(Sky.moonAt(utc(2024, 6, 6, 12, 38), 0.0, 0.0).lit < 0.005)
        assertTrue(Sky.moonAt(utc(2024, 6, 22, 1, 8), 0.0, 0.0).lit > 0.995)
        assertTrue(Sky.moonAt(utc(2024, 6, 14, 0, 0), 0.0, 0.0).waxing)
        assertTrue(!Sky.moonAt(utc(2024, 6, 28, 0, 0), 0.0, 0.0).waxing)
    }

    @Test fun theMoonRisesAndSetsOnTheHorizon() {
        val from = utc(2024, 6, 21, 12, 0)
        val (rise, set) = Sky.moonTimes(from, 51.5074, -0.1278)
        assertNotNull(rise)
        assertNotNull(set)
        assertEquals(-0.83, Sky.moonAt(rise!!, 51.5074, -0.1278).spot.altitude, 0.2)
        assertEquals(-0.83, Sky.moonAt(set!!, 51.5074, -0.1278).spot.altitude, 0.2)
        // A full moon rises about when the sun sets.
        assertTrue(abs(rise - utc(2024, 6, 21, 20, 21)) < 90 * 60_000L)
    }

    @Test fun distancesAndBearings() {
        // One degree of latitude is about 111.2 km.
        assertEquals(111_195.0, Geo.distance(0.0, 0.0, 1.0, 0.0), 30.0)
        assertEquals(0.0, Geo.bearing(10.0, 20.0, 11.0, 20.0), 0.01)
        assertEquals(90.0, Geo.bearing(0.0, 20.0, 0.0, 21.0), 0.01)
        assertEquals(180.0, Geo.bearing(11.0, 20.0, 10.0, 20.0), 0.01)
        assertEquals(270.0, Geo.bearing(0.0, 21.0, 0.0, 20.0), 0.01)
        val (east, north) = Geo.offset(22.0, 88.0, 22.001, 88.001)
        assertEquals(Geo.distance(22.0, 88.0, 22.001, 88.001), kotlin.math.hypot(east, north), 0.5)
    }
}
