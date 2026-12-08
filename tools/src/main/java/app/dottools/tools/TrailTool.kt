package app.dottools.tools

import android.Manifest
import android.hardware.GeomagneticField
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.Geo
import app.dottools.data.Place
import app.dottools.data.Settings
import app.dottools.engine.Trail
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberHeading
import app.dottools.sensors.rememberLocation
import app.dottools.ui.Corner
import app.dottools.ui.DotButton
import app.dottools.ui.HoldButton
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private fun walked(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
    else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}

/**
 * Marks where you walk as a line of dots and always knows the way back to where you started:
 * a bearing, a distance, and an arrow that turns as you turn. GPS only; no signal and no map needed.
 */
@Composable
fun TrailTool(env: ToolEnv) {
    val fine = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    if (!fine) {
        NeedsPermission(
            "Trail needs precise location to mark where you walk. The trail stays on this phone.",
            env,
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
        return
    }
    val p = LocalPalette.current
    val context = LocalContext.current
    val state by Trail.state.collectAsState()
    val places by Settings.places.collectAsState()
    val loc by rememberLocation(active = true)
    val heading by rememberHeading()
    var note by remember { mutableStateOf<String?>(null) }
    var noteKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(noteKey) {
        if (note != null) {
            delay(2200)
            note = null
        }
    }
    val now by produceState(System.currentTimeMillis(), state.recording) {
        value = System.currentTimeMillis()
        while (state.recording) {
            delay(1000)
            value = System.currentTimeMillis()
        }
    }

    val here = loc
    val start = state.points.firstOrNull()
    val end = state.points.lastOrNull()
    // Where "you" are: the live fix, or the end of the trail if GPS hasn't answered yet.
    val youLat = here?.latitude ?: end?.lat
    val youLon = here?.longitude ?: end?.lon
    val origin = start ?: end
    val originLat = origin?.lat ?: youLat
    val originLon = origin?.lon ?: youLon

    val declination = remember(youLat?.toInt(), youLon?.toInt()) {
        if (youLat == null || youLon == null) 0f
        else GeomagneticField(youLat.toFloat(), youLon.toFloat(), (here?.altitude ?: 0.0).toFloat(), System.currentTimeMillis()).declination
    }
    val facing = heading?.let { ((it.degrees + declination) % 360f + 360f) % 360f }

    val back = if (start != null && youLat != null && youLon != null) {
        Geo.bearing(youLat, youLon, start.lat, start.lon).toFloat() to Geo.distance(youLat, youLon, start.lat, start.lon).toFloat()
    } else {
        null
    }

    fun project(lat: Double, lon: Double): Offset {
        val (east, north) = Geo.offset(originLat ?: lat, originLon ?: lon, lat, lon)
        return Offset(east.toFloat(), north.toFloat())
    }
    val line = remember(state.points, originLat, originLon) { state.points.map { project(it.lat, it.lon) } }
    val you = if (youLat != null && youLon != null) project(youLat, youLon) else null
    // Only saved spots near enough to matter: within 5 km, or three times the trail's reach.
    val reach = maxOf(5000f, 3f * (line.maxOfOrNull { it.getDistance() } ?: 0f))
    val spots = if (originLat == null || originLon == null) emptyList() else places.mapNotNull { place ->
        val at = project(place.lat, place.lon)
        if (at.getDistance() <= reach) TrailMark(at.x, at.y, place.name) else null
    }

    fun saveSpot() {
        val h = here ?: return
        val name = "Spot ${places.size + 1}"
        Settings.addPlace(Place(name, h.latitude, h.longitude, System.currentTimeMillis()))
        note = "Saved as $name"
        noteKey++
    }

    val status = when {
        here == null -> "FINDING YOU"
        state.recording && state.points.isEmpty() -> "WAITING FOR A GOOD FIX · ±${here.accuracy.roundToInt()} M"
        state.recording -> "RECORDING · ±${here.accuracy.roundToInt()} M"
        else -> "GPS ±${here.accuracy.roundToInt()} M"
    }

    val has3dFix = here?.let { it.hasAltitude() && it.accuracy <= 25f } == true
    var had3dFix by remember { mutableStateOf(false) }
    var fixPulse by remember { mutableIntStateOf(0) }
    LaunchedEffect(has3dFix) {
        if (has3dFix && !had3dFix) {
            had3dFix = true
            fixPulse++
        }
    }

    if (env.compact) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label(if (back != null) "BACK TO START" else "TRAIL")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Num(back?.let { "${pad3(it.first)}°" } ?: "—", 40.sp)
                    Num(back?.let { distanceText(it.second) } ?: "", 20.sp, color = p.accent)
                }
                if (back != null && facing != null) {
                    Icon(Icons.Arrow, "Direction back to the start", tint = p.accent, modifier = Modifier.size(52.dp).rotate(back.first - facing))
                }
            }
            Label(note ?: status, color = if (note != null || state.recording) p.accent else p.muted)
            Spacer(Modifier.weight(1f))
            if (state.recording) {
                DotButton("Stop trail", Modifier.fillMaxWidth(), primary = true, touch = Touch.DETENT) { Trail.stop(context) }
            } else {
                DotButton(if (state.points.isEmpty()) "Start trail" else "Carry on", Modifier.fillMaxWidth(), primary = true, touch = Touch.CONFIRM) {
                    if (state.points.isEmpty()) Trail.start(context) else Trail.resume(context)
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(Corner)
                .background(p.surface)
                .border(1.dp, p.line, Corner),
        ) {
            TrailPlot(line, you, facing, spots, Modifier.fillMaxSize())
            app.dottools.ui.DotLockShockwave(trigger = fixPulse, modifier = Modifier.matchParentSize(), color = p.accent)
            Label(note ?: status, Modifier.align(Alignment.TopStart).padding(12.dp), color = if (note != null || state.recording) p.accent else p.muted)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(if (back != null) "BACK TO START" else "NO TRAIL YET")
                Row(verticalAlignment = Alignment.Bottom) {
                    Num(back?.let { "${pad3(it.first)}°" } ?: "—", 48.sp)
                    Spacer(Modifier.width(10.dp))
                    Num(back?.let { distanceText(it.second) } ?: "", 22.sp, color = p.accent, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            if (back != null && facing != null) {
                // Turns as you turn: walk the way it points.
                Icon(Icons.Arrow, "Direction back to the start", tint = p.accent, modifier = Modifier.size(56.dp).rotate(back.first - facing))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TrailStat("WALKED", if (state.points.size > 1) distanceText(state.distance.toFloat()) else "—", Modifier.weight(1f))
            TrailStat("TIME", if (state.startedAt > 0L) walked(state.elapsed(now)) else "—", Modifier.weight(1f))
            TrailStat("POINTS", "${state.points.size}", Modifier.weight(1f))
        }
        val stopped = !state.recording && state.points.isNotEmpty()
        Row(Modifier.padding(bottom = if (stopped) 0.dp else 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                state.recording -> DotButton("Stop trail", Modifier.weight(1.3f), primary = true, touch = Touch.DETENT) { Trail.stop(context) }
                stopped -> DotButton("Carry on", Modifier.weight(1.3f), primary = true, touch = Touch.CONFIRM) { Trail.resume(context) }
                else -> DotButton("Start trail", Modifier.weight(1.3f), primary = true, touch = Touch.CONFIRM) { Trail.start(context) }
            }
            DotButton("Save spot", Modifier.weight(1f), enabled = here != null, icon = Icons.Pin, touch = Touch.CONFIRM) { saveSpot() }
        }
        if (stopped) {
            HoldButton("Hold to clear this trail", Modifier.fillMaxWidth().padding(bottom = 16.dp)) { Trail.clear(context) }
        }
    }
}

@Composable
private fun TrailStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(label)
        Num(value, 20.sp)
    }
}
