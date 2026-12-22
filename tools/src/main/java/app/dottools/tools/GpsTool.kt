package app.dottools.tools

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.location.Location
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Place
import app.dottools.data.Settings
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberLocation
import app.dottools.sensors.rememberSky
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.Hairline
import app.dottools.ui.Haptics
import app.dottools.ui.IconTap
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Title
import app.dottools.ui.Touch
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun GpsTool(env: ToolEnv) {
    val fine = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    if (!fine) {
        NeedsPermission(
            "LOCATION",
            env,
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
        return
    }
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val loc by rememberLocation(active = true)
    val sky by rememberSky(active = true)
    val places by Settings.places.collectAsState()
    var note by remember { mutableStateOf<String?>(null) }
    var noteKey by remember { mutableIntStateOf(0) }
    var fixPulse by remember { mutableIntStateOf(0) }
    var hadFix by remember { mutableStateOf(false) }

    val has3dFix = loc?.let { it.hasAltitude() && it.accuracy <= 25f } == true
    LaunchedEffect(has3dFix) {
        if (has3dFix && !hadFix) {
            hadFix = true
            fixPulse++
            Haptics.play(view, Touch.CONFIRM)
        }
    }
    LaunchedEffect(noteKey) {
        if (note != null) {
            delay(1800)
            note = null
        }
    }
    fun say(text: String) {
        note = text
        noteKey++
    }

    val here = loc
    val used = sky.count { it.used }
    val lat = here?.let { coord(it.latitude, "N", "S") } ?: "—"
    val lon = here?.let { coord(it.longitude, "E", "W") } ?: "—"
    val plain = here?.let { String.format(Locale.US, "%.6f, %.6f", it.latitude, it.longitude) }

    fun copy() {
        val text = plain ?: return
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Location", text))
        say("COPIED")
    }

    fun share() {
        val h = here ?: return
        val link = String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", h.latitude, h.longitude)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, link)
        }
        env.onLeave()
        context.startActivity(Intent.createChooser(send, "Share location").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun save() {
        val h = here ?: return
        val existing = places.mapTo(mutableSetOf()) { it.name }
        var n = (places.mapNotNull { it.name.removePrefix("Spot ").toIntOrNull() }.maxOrNull() ?: 0) + 1
        while ("Spot $n" in existing) n++
        val name = "Spot $n"
        Settings.addPlace(Place(name, h.latitude, h.longitude, System.currentTimeMillis()))
        say(name.uppercase())
    }

    val status = when {
        here == null -> "SEARCHING"
        else -> "±${here.accuracy.roundToInt()} M · $used/${sky.size} SAT"
    }

    if (env.compact) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("LATITUDE")
            Num(lat, 26.sp)
            Label("LONGITUDE")
            Num(lon, 26.sp)
            Label(note ?: status, color = if (note != null) p.accent else p.muted)
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DotButton("Copy", Modifier.weight(1f), enabled = here != null, icon = Icons.Copy) { copy() }
                DotButton("Save", Modifier.weight(1f), enabled = here != null, primary = true, icon = Icons.Pin, touch = Touch.CONFIRM) { save() }
            }
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label("LATITUDE")
            Num(lat, 38.sp)
            Spacer(Modifier.padding(top = 6.dp))
            Label("LONGITUDE")
            Num(lon, 38.sp)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            SkyPlot(sky, Modifier.fillMaxWidth(0.82f))
            DotLockShockwave(trigger = fixPulse, modifier = Modifier.matchParentSize(), color = p.accent)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("ACCURACY", here?.let { "±${it.accuracy.roundToInt()}" } ?: "—", "M", Modifier.weight(1f))
            Stat("ALTITUDE", here?.takeIf { it.hasAltitude() }?.let { "${it.altitude.roundToInt()}" } ?: "—", "M", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("SPEED", here?.takeIf { it.hasSpeed() }?.let { "${(it.speed * 3.6f).roundToInt()}" } ?: "0", "KM/H", Modifier.weight(1f))
            Stat("SATELLITES", "$used", "OF ${sky.size}", Modifier.weight(1f))
        }
        AnimatedVisibility(note != null, enter = fadeIn(), exit = fadeOut()) {
            Label(note ?: "", color = p.accent)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton("Copy", Modifier.weight(1f), enabled = here != null, icon = Icons.Copy) { copy() }
            DotButton("Share", Modifier.weight(1f), enabled = here != null, icon = Icons.Share) { share() }
            DotButton("Save spot", Modifier.weight(1.3f), enabled = here != null, primary = true, icon = Icons.Pin, touch = Touch.CONFIRM) { save() }
        }
        if (places.isNotEmpty()) {
            Label("SAVED SPOTS · THE COMPASS CAN POINT TO THEM")
            Card {
                places.forEachIndexed { i, place ->
                    if (i > 0) Hairline(Modifier.padding(vertical = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Title(place.name)
                            val d = here?.let {
                                val res = FloatArray(1)
                                Location.distanceBetween(it.latitude, it.longitude, place.lat, place.lon, res)
                                distanceText(res[0])
                            }
                            Label(listOfNotNull(d, String.format(Locale.US, "%.4f, %.4f", place.lat, place.lon)).joinToString(" · "))
                        }
                        Spacer(Modifier.width(8.dp))
                        IconTap(Icons.Close, "Remove ${place.name}") { Settings.removePlace(i) }
                    }
                }
            }
        }
        Spacer(Modifier.padding(bottom = 12.dp))
    }
}

@Composable
private fun Stat(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Card(modifier) {
        Label(label)
        Spacer(Modifier.padding(top = 6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Num(value, 26.sp)
            Spacer(Modifier.width(5.dp))
            Label(unit, Modifier.padding(bottom = 4.dp))
        }
    }
}
