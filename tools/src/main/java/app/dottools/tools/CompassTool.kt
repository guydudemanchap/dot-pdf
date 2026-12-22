package app.dottools.tools

import android.Manifest
import android.hardware.GeomagneticField
import android.hardware.SensorManager
import android.location.Location
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Settings
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberHeading
import app.dottools.sensors.rememberLocation
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Segmented
import app.dottools.ui.Title
import app.dottools.ui.Touch
import kotlin.math.abs
import kotlin.math.roundToInt

private fun norm(d: Float) = ((d % 360f) + 360f) % 360f

/** Signed difference a − b in −180..180. */
private fun diff(a: Float, b: Float): Float {
    var d = norm(a) - norm(b)
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
}

@Composable
fun CompassTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val heading by rememberHeading()
    val trueNorth by Settings.trueNorth.collectAsState()
    val places by Settings.places.collectAsState()
    val targetIndex by Settings.compassTarget.collectAsState()
    val target = places.getOrNull(targetIndex)
    val fine = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = rememberGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
    val haveLocation = fine || coarse
    val loc by rememberLocation(active = haveLocation && (trueNorth || target != null))

    val here = loc
    val declination = remember(here?.latitude?.toInt(), here?.longitude?.toInt()) {
        if (here == null) 0f else GeomagneticField(here.latitude.toFloat(), here.longitude.toFloat(), here.altitude.toFloat(), System.currentTimeMillis()).declination
    }
    val raw = heading?.degrees ?: 0f
    val shown = norm(raw + if (trueNorth && here != null) declination else 0f)

    // A saved place: true bearing from here, drawn on the same north as the dial.
    var distance = 0f
    val targetBearing: Float? = if (target != null && here != null) {
        val res = FloatArray(2)
        Location.distanceBetween(here.latitude, here.longitude, target.lat, target.lon, res)
        distance = res[0]
        norm(res[1] - if (trueNorth) 0f else declination)
    } else {
        null
    }

    val locked by Settings.compassLocked.collectAsState()

    // Feel the dial: a tick every 15°, a firmer detent at each cardinal point.
    val bucket = (shown / 15f).toInt()
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(bucket) {
        if (first[0]) first[0] = false else Haptics.play(view, if (bucket % 6 == 0) Touch.DETENT else Touch.TICK)
    }
    val onLock = locked?.let { abs(diff(shown, it)) < 1.5f } ?: false
    LaunchedEffect(onLock) { if (onLock) Haptics.play(view, Touch.CONFIRM) }
    val onTarget = targetBearing?.let { abs(diff(shown, it)) < 3f } ?: false
    LaunchedEffect(onTarget) { if (onTarget) Haptics.play(view, Touch.CONFIRM) }
    val onCardinal = heading != null && minOf(
        abs(diff(shown, 0f)),
        abs(diff(shown, 90f)),
        abs(diff(shown, 180f)),
        abs(diff(shown, 270f)),
    ) < 1.0f
    val cardinalPulse = app.dottools.ui.rememberDebouncedPulse(onCardinal, rearmMs = 350L)

    val accuracy = heading?.accuracy ?: SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
    val accuracyText = when (accuracy) {
        SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "ACCURACY HIGH"
        SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "ACCURACY OK"
        else -> "ACCURACY LOW"
    }

    if (env.compact) {
        Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CompassDial(shown, targetBearing, Modifier.fillMaxSize(), numbers = false, locked = locked)
                app.dottools.ui.DotLockShockwave(trigger = cardinalPulse, modifier = Modifier.matchParentSize(), color = p.accent)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Num("${pad3(shown)}°", 40.sp)
                Spacer(Modifier.width(8.dp))
                Label(cardinal(shown), Modifier.padding(bottom = 6.dp))
            }
            val lk = locked
            if (lk != null) {
                val d = diff(shown, lk)
                Label(
                    if (abs(d) < 1.5f) "LOCKED ${pad3(lk)}° · ON COURSE" else "LOCKED ${pad3(lk)}° · ${abs(d).roundToInt()}° ${if (d > 0) "L" else "R"}",
                    color = p.accent,
                )
            } else if (target != null && targetBearing != null) {
                Label("${target.name} · ${distanceText(distance)}", color = if (onTarget) p.accent else p.muted)
            }
            DotButton(
                if (locked == null) "Lock" else "Unlock",
                Modifier.fillMaxWidth(),
                icon = if (locked == null) Icons.Lock else Icons.Unlock,
                primary = locked != null,
                touch = Touch.CONFIRM,
            ) { Settings.setCompassLocked(if (locked == null) shown else null) }
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            CompassDial(shown, targetBearing, Modifier.fillMaxWidth(), locked = locked)
            app.dottools.ui.DotLockShockwave(trigger = cardinalPulse, modifier = Modifier.matchParentSize(), color = p.accent)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Num("${pad3(shown)}°", 80.sp)
            Spacer(Modifier.width(10.dp))
            Label(cardinal(shown), Modifier.padding(bottom = 12.dp), size = 15.sp)
        }
        Label("${if (trueNorth && here != null) "TRUE" else "MAGNETIC"} · $accuracyText")

        if (accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW) {
            Card {
                Label("CALIBRATE · FIGURE 8", color = p.accent)
            }
        }

        val lk = locked
        if (lk != null) {
            val d = diff(shown, lk)
            Card {
                Label("LOCKED · ${pad3(lk)}°", color = p.accent)
                Spacer(Modifier.height(6.dp))
                Title(if (abs(d) < 1.5f) "0°" else "${abs(d).roundToInt()}° ${if (d > 0) "L" else "R"}")
            }
        }

        Card(Modifier.clickable {
            if (places.isNotEmpty()) {
                val next = if (targetIndex + 1 >= places.size) -1 else targetIndex + 1
                Settings.setCompassTarget(next)
                Haptics.play(view, Touch.DETENT)
            }
        }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).border(2.dp, if (target != null) p.accent else p.line, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    val rel = if (targetBearing != null) diff(targetBearing, shown) else 0f
                    Icon(Icons.Arrow, null, tint = if (target != null) p.accent else p.muted, modifier = Modifier.size(16.dp).rotate(rel))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Label(if (target != null) "TARGET" else "WAYPOINT")
                    when {
                        places.isEmpty() -> Label("NO SPOTS")
                        target == null -> Label(places.first().name.uppercase(), color = p.fg)
                        !haveLocation -> Label("${target.name.uppercase()} · GPS")
                        targetBearing == null -> Label("${target.name.uppercase()} · …")
                        else -> {
                            val rel = diff(targetBearing, shown)
                            Label(
                                "${target.name.uppercase()} · ${if (abs(rel) < 3f) "0°" else "${abs(rel).roundToInt()}° ${if (rel > 0) "R" else "L"}"}",
                                color = p.fg,
                            )
                        }
                    }
                }
                if (target != null && targetBearing != null) Num(distanceText(distance), 18.sp)
            }
        }

        if ((trueNorth || target != null) && !haveLocation) {
            val ask = env.requestPermissions
            if (ask != null) {
                DotButton("LOCATION", modifier = Modifier.fillMaxWidth()) {
                    ask(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Segmented(
                listOf(false to "Magnetic", true to "True"),
                trueNorth,
                Modifier.weight(1f),
            ) { Settings.setTrueNorth(it) }
            DotButton(
                if (locked == null) "Lock" else "Unlock",
                icon = if (locked == null) Icons.Lock else Icons.Unlock,
                primary = locked != null,
                touch = Touch.CONFIRM,
            ) { Settings.setCompassLocked(if (locked == null) shown else null) }
        }
    }
}

