package app.dottools.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Where the sun and moon are, from nothing but the time and a position. No network, no tables.
 * The formulas are the low-precision ones from the Astronomical Almanac: the sun to about a
 * hundredth of a degree, the moon to about a third of one, which puts rise and set times within
 * a minute or two.
 */
object Sky {
    /** A direction in the sky. Azimuth runs clockwise from north; altitude is above the horizon. */
    data class Spot(val azimuth: Double, val altitude: Double)

    class SunDay(
        val rise: Long?,
        val set: Long?,
        /** Civil dawn and dusk: light enough to see by without a torch. */
        val firstLight: Long?,
        val lastLight: Long?,
        /** The sun's track across the sky while it is up, for drawing. */
        val path: List<Spot>,
    )

    class Moon(val spot: Spot, /** 0 new, 1 full. */ val lit: Double, val waxing: Boolean)

    private const val RAD = PI / 180.0
    private const val DAY = 86_400_000L

    /** Sun's upper edge on the horizon, allowing for the bending of light. */
    private const val SUN_EDGE = -0.833
    private const val CIVIL = -6.0
    private const val MOON_EDGE = -0.83

    private fun norm(d: Double): Double = ((d % 360.0) + 360.0) % 360.0
    private fun sinD(d: Double) = sin(d * RAD)
    private fun cosD(d: Double) = cos(d * RAD)

    /** Days since noon on 1 January 2000 (UTC). */
    private fun days(ms: Long): Double = ms / 86_400_000.0 + 2440587.5 - 2451545.0

    private class Equatorial(val ra: Double, val dec: Double, val eclipticLon: Double, val parallax: Double)

    private fun sun(n: Double): Equatorial {
        val g = norm(357.529 + 0.98560028 * n)
        val q = norm(280.459 + 0.98564736 * n)
        val l = norm(q + 1.915 * sinD(g) + 0.020 * sinD(2 * g))
        val e = 23.439 - 0.00000036 * n
        val ra = atan2(cosD(e) * sinD(l), cosD(l)) / RAD
        val dec = asin(sinD(e) * sinD(l)) / RAD
        return Equatorial(norm(ra), dec, l, 0.0)
    }

    private fun moon(n: Double): Equatorial {
        val t = n / 36525.0
        val l = norm(
            218.32 + 481267.881 * t +
                6.29 * sinD(135.0 + 477198.87 * t) -
                1.27 * sinD(259.3 - 413335.36 * t) +
                0.66 * sinD(235.7 + 890534.22 * t) +
                0.21 * sinD(269.9 + 954397.74 * t) -
                0.19 * sinD(357.5 + 35999.05 * t) -
                0.11 * sinD(186.5 + 966404.03 * t),
        )
        val b = 5.13 * sinD(93.3 + 483202.02 * t) +
            0.28 * sinD(228.2 + 960400.89 * t) -
            0.28 * sinD(318.3 + 6003.15 * t) -
            0.17 * sinD(217.6 - 407332.21 * t)
        val parallax = 0.9508 +
            0.0518 * cosD(135.0 + 477198.87 * t) +
            0.0095 * cosD(259.3 - 413335.36 * t) +
            0.0078 * cosD(235.7 + 890534.22 * t) +
            0.0028 * cosD(269.9 + 954397.74 * t)
        val e = 23.439 - 0.00000036 * n
        val ra = atan2(sinD(l) * cosD(e) - tan(b * RAD) * sinD(e), cosD(l)) / RAD
        val dec = asin(sinD(b) * cosD(e) + cosD(b) * sinD(e) * sinD(l)) / RAD
        return Equatorial(norm(ra), dec, l, parallax)
    }

    private fun horizon(body: Equatorial, n: Double, lat: Double, lon: Double): Spot {
        val gmst = norm(280.46061837 + 360.98564736629 * n)
        val h = (gmst + lon - body.ra) * RAD
        val phi = lat * RAD
        val d = body.dec * RAD
        val alt = asin((sin(phi) * sin(d) + cos(phi) * cos(d) * cos(h)).coerceIn(-1.0, 1.0))
        val az = atan2(-sin(h), tan(d) * cos(phi) - sin(phi) * cos(h))
        // Seen from the surface rather than the Earth's centre: matters for the moon, not the sun.
        return Spot(norm(az / RAD), alt / RAD - body.parallax * cos(alt))
    }

    fun sunAt(ms: Long, lat: Double, lon: Double): Spot = days(ms).let { horizon(sun(it), it, lat, lon) }

    /** The sun's tilt north or south of the equator, in degrees. */
    fun sunDeclination(ms: Long): Double = sun(days(ms)).dec

    fun moonAt(ms: Long, lat: Double, lon: Double): Moon {
        val n = days(ms)
        val m = moon(n)
        val s = sun(n)
        val apart = norm(m.eclipticLon - s.eclipticLon)
        return Moon(horizon(m, n, lat, lon), (1 - cosD(apart)) / 2, waxing = apart < 180.0)
    }

    /** The first time in [from, to) the altitude climbs through [edge], and the first time it falls through it. */
    private fun crossings(from: Long, to: Long, edge: Double, altitude: (Long) -> Double): Pair<Long?, Long?> {
        val step = 4 * 60_000L
        var up: Long? = null
        var down: Long? = null
        var t0 = from
        var a0 = altitude(t0) - edge
        while (t0 < to && (up == null || down == null)) {
            val t1 = minOf(t0 + step, to)
            val a1 = altitude(t1) - edge
            if (a0 < 0 && a1 >= 0 && up == null) up = t0 + ((t1 - t0) * (-a0 / (a1 - a0))).toLong()
            if (a0 >= 0 && a1 < 0 && down == null) down = t0 + ((t1 - t0) * (a0 / (a0 - a1))).toLong()
            t0 = t1
            a0 = a1
        }
        return up to down
    }

    /** The sun's day starting at [dayStart], which should be local midnight. */
    fun sunDay(dayStart: Long, lat: Double, lon: Double): SunDay {
        val alt = { t: Long -> sunAt(t, lat, lon).altitude }
        val (rise, set) = crossings(dayStart, dayStart + DAY, SUN_EDGE, alt)
        val (first, last) = crossings(dayStart, dayStart + DAY, CIVIL, alt)
        val path = ArrayList<Spot>()
        var t = dayStart
        while (t <= dayStart + DAY) {
            val s = sunAt(t, lat, lon)
            if (s.altitude > SUN_EDGE) path.add(s)
            t += 10 * 60_000L
        }
        return SunDay(rise, set, first, last, path)
    }

    /** The moon's next rise and next set within a day of [from]. */
    fun moonTimes(from: Long, lat: Double, lon: Double): Pair<Long?, Long?> =
        crossings(from, from + DAY, MOON_EDGE) { moonAt(it, lat, lon).spot.altitude }
}

/** Distances and directions over the ground. */
object Geo {
    private const val EARTH = 6_371_008.8
    private const val RAD = PI / 180.0

    /** Metres between two positions, along the surface. */
    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * RAD
        val dLon = (lon2 - lon1) * RAD
        val a = sin(dLat / 2) * sin(dLat / 2) + cos(lat1 * RAD) * cos(lat2 * RAD) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH * asin(kotlin.math.sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** The compass direction to set out in to go from the first position to the second. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLon = (lon2 - lon1) * RAD
        val y = sin(dLon) * cos(lat2 * RAD)
        val x = cos(lat1 * RAD) * sin(lat2 * RAD) - sin(lat1 * RAD) * cos(lat2 * RAD) * cos(dLon)
        return ((atan2(y, x) / RAD) % 360.0 + 360.0) % 360.0
    }

    /** Metres east and north of an origin, good over the few kilometres of a walk. */
    fun offset(originLat: Double, originLon: Double, lat: Double, lon: Double): Pair<Double, Double> {
        val east = (lon - originLon) * RAD * EARTH * cos(originLat * RAD)
        val north = (lat - originLat) * RAD * EARTH
        return east to north
    }
}
