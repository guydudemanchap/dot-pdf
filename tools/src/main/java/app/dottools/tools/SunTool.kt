package app.dottools.tools

import android.Manifest
import android.hardware.GeomagneticField
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.Sky
import app.dottools.data.Settings
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberHeading
import app.dottools.sensors.rememberLocation
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.Hairline
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Title
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private fun hoursMinutes(ms: Long): String {
    val m = (ms / 60_000).coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
}

private fun midnightBefore(ms: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ms
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun moonName(lit: Double, waxing: Boolean): String = when {
    lit < 0.03 -> "New moon"
    lit > 0.97 -> "Full moon"
    lit in 0.45..0.55 -> if (waxing) "First quarter" else "Last quarter"
    lit < 0.5 -> if (waxing) "Waxing crescent" else "Waning crescent"
    else -> if (waxing) "Waxing gibbous" else "Waning gibbous"
}

/**
 * How much daylight is left, where the sun and moon are, and when they rise and set.
 * Worked out on the phone from the clock and your position, so it works with no signal at all.
 */
@Composable
fun SunTool(env: ToolEnv) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val granted = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION) || rememberGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
    val places by Settings.places.collectAsState()
    val loc by rememberLocation(active = granted)
    val heading by rememberHeading()

    // Without GPS, the last spot you saved is close enough: the sun moves little over a day's walk.
    val fallback = places.maxByOrNull { it.time }
    val here = loc
    val lat = here?.latitude ?: fallback?.lat
    val lon = here?.longitude ?: fallback?.lon
    if (lat == null || lon == null) {
        if (!granted) {
            NeedsPermission(
                "The sun's times depend on where you are. Your position is used on the phone and goes nowhere.",
                env,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        } else {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Body("Finding where you are. Under open sky this takes a few seconds.", color = p.muted, size = 15.sp)
            }
        }
        return
    }

    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(10_000)
        }
    }
    // Recomputed when the day changes or you have moved a tenth of a degree (about 10 km).
    val dayStart = midnightBefore(now)
    val latKey = (lat * 10).roundToInt()
    val lonKey = (lon * 10).roundToInt()
    val day = remember(dayStart, latKey, lonKey) { Sky.sunDay(dayStart, lat, lon) }
    val tomorrow = remember(dayStart, latKey, lonKey) { Sky.sunDay(dayStart + 86_400_000L, lat, lon) }
    val trackTimes = remember(day) {
        val rise = day.rise
        val set = day.set
        if (rise == null || set == null || set <= rise) emptyList() else (rise..set step 10 * 60_000L).toList() + set
    }
    val track = remember(trackTimes, latKey, lonKey) { trackTimes.map { Sky.sunAt(it, lat, lon) } }
    val sun = Sky.sunAt(now, lat, lon)
    // The part of today's path already travelled is lit, but only while the sun is up.
    val done = if (sun.altitude > -0.83) trackTimes.count { it <= now } else 0
    val moon = Sky.moonAt(now, lat, lon)
    val moonTimes = remember(now / 600_000L, latKey, lonKey) { Sky.moonTimes(now, lat, lon) }
    val declination = remember(latKey, lonKey) {
        GeomagneticField(lat.toFloat(), lon.toFloat(), (here?.altitude ?: 0.0).toFloat(), System.currentTimeMillis()).declination
    }
    // The sun's bearing is from true north; the phone's compass reads magnetic north.
    val facing = heading?.let { ((it.degrees + declination) % 360f + 360f) % 360f }

    val clock = remember { DateFormat.getTimeFormat(context) }
    fun time(ms: Long?): String = if (ms == null) "—" else clock.format(Date(ms))

    val rise = day.rise
    val set = day.set
    val last = day.lastLight
    val (headline, count) = when {
        rise != null && now < rise -> "SUNRISE IN" to hoursMinutes(rise - now)
        set != null && now < set -> "LIGHT LEFT" to hoursMinutes(set - now)
        last != null && now < last -> "DUSK · LAST LIGHT IN" to hoursMinutes(last - now)
        tomorrow.rise != null -> "DARK · SUNRISE IN" to hoursMinutes(tomorrow.rise!! - now)
        sun.altitude > 0 -> "THE SUN DOESN'T SET TODAY" to "24:00"
        else -> "THE SUN DOESN'T RISE TODAY" to "00:00"
    }
    val sunUp = sun.altitude > -0.83
    val source = when {
        here != null -> "FOR WHERE YOU ARE · ±${here.accuracy.roundToInt()} M"
        else -> "FOR YOUR LAST SAVED SPOT · ${fallback?.name?.uppercase() ?: ""}"
    }

    if (env.compact) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Label(headline, color = if (sunUp) p.accent else p.muted)
            Num(count, 40.sp)
            SunDial(facing, track, done, sun, moon.spot, Modifier.weight(1f, fill = false).fillMaxWidth(0.8f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("RISE ${time(rise)}", color = p.fg)
                Label("SET ${time(set)}", color = p.fg)
            }
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(headline, color = if (sunUp) p.accent else p.muted)
            Num(count, 56.sp)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            SunDial(facing, track, done, sun, moon.spot, Modifier.fillMaxWidth(0.9f))
        }
        Body(
            if (facing != null) {
                "Hold the phone flat. The dot points at the sun. If it doesn't, something nearby is pulling the compass off: step away from metal and check again."
            } else {
                "North is at the top. This phone has no compass, so turn yourself until the dot lines up with the sun to find north."
            },
            color = p.muted, size = 13.sp,
        )
        Card {
            SunRow("SUN NOW", if (sunUp) "${pad3(sun.azimuth.toFloat())}°" else "DOWN", if (sunUp) "${sun.altitude.roundToInt().coerceAtLeast(0)}° UP" else "", accent = sunUp)
            Hairline(Modifier.padding(vertical = 10.dp))
            SunRow("FIRST LIGHT", "", time(day.firstLight))
            Hairline(Modifier.padding(vertical = 10.dp))
            SunRow("RISE", rise?.let { "${pad3(Sky.sunAt(it, lat, lon).azimuth.toFloat())}°" } ?: "", time(rise))
            Hairline(Modifier.padding(vertical = 10.dp))
            SunRow("SET", set?.let { "${pad3(Sky.sunAt(it, lat, lon).azimuth.toFloat())}°" } ?: "", time(set))
            Hairline(Modifier.padding(vertical = 10.dp))
            SunRow("LAST LIGHT", "", time(last))
        }
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MoonFace(moon.lit.toFloat(), moon.waxing, southern = lat < 0, modifier = Modifier.size(44.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Title(moonName(moon.lit, moon.waxing))
                    val up = moon.spot.altitude > 0
                    val (moonRise, moonSet) = moonTimes
                    Label(
                        when {
                            up && moonSet != null -> "UP NOW · SETS ${time(moonSet)}"
                            up -> "UP NOW"
                            moonRise != null -> "RISES ${time(moonRise)}"
                            else -> "DOWN FOR THE NEXT DAY"
                        },
                    )
                }
                Num("${(moon.lit * 100).roundToInt()}%", 22.sp)
            }
            Spacer(Modifier.height(10.dp))
            Body(
                when {
                    moon.lit > 0.6 -> "Bright enough to walk by on open ground while it is up."
                    moon.lit > 0.25 -> "Some light while it is up. Shapes, not detail."
                    else -> "Little or no moonlight. Plan to be where you're going before last light."
                },
                color = p.muted, size = 13.sp,
            )
        }
        Label(source)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SunRow(label: String, middle: String, value: String, accent: Boolean = false) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(label, Modifier.weight(1f))
        if (middle.isNotEmpty()) Num(middle, 20.sp, color = if (accent) p.accent else p.muted)
        Spacer(Modifier.width(18.dp))
        Num(value, 20.sp)
    }
}
