package app.dottools.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Accent
import app.dottools.data.Settings
import app.dottools.data.SurfaceStyle
import app.dottools.data.ThemeMode
import app.dottools.hardware.GlyphBridge
import app.dottools.sensors.PermissionTick
import app.dottools.sensors.rememberGranted
import app.dottools.tools.pad3
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotSlider
import app.dottools.ui.DotSwitch
import app.dottools.ui.Hairline
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.ScreenHeader
import app.dottools.ui.Segmented
import app.dottools.ui.SettingRow
import app.dottools.ui.Title
import app.dottools.ui.Touch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Unified Settings screen: Style, Edge Panel, Phone (4a) Glyph Bar, and Calibration & System.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onStyle: () -> Unit,
    onPanel: () -> Unit,
    requestPermissions: (Array<String>) -> Unit,
    onPanelToggle: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val style by Settings.style.collectAsState()
    val panel by Settings.panel.collectAsState()
    val a4 by Settings.a4.collectAsState()
    val soundOffset by Settings.soundOffset.collectAsState()
    val rulerScale by Settings.rulerScale.collectAsState()
    val trueNorth by Settings.trueNorth.collectAsState()
    val compassLocked by Settings.compassLocked.collectAsState()
    val places by Settings.places.collectAsState()

    val glyphSupported by GlyphBridge.supported.collectAsState()
    val glyphEnabled by GlyphBridge.enabled.collectAsState()
    val glyphBrightness by GlyphBridge.brightness.collectAsState()

    val tick = PermissionTick.value
    val canDraw = remember(tick) { Settings.canDrawOverlays(context) }
    val locationGranted = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val micGranted = rememberGranted(Manifest.permission.RECORD_AUDIO)

    Column(Modifier.fillMaxSize().background(p.bg).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("SETTINGS", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ── STYLE ──
            Label("STYLE", Modifier.padding(top = 4.dp))
            Card {
                Title("Appearance")
                Spacer(Modifier.height(10.dp))
                Segmented(
                    listOf(ThemeMode.NIGHT to "Night", ThemeMode.DAY to "Day"),
                    style.mode,
                    Modifier.fillMaxWidth(),
                ) { Settings.updateStyle { s -> s.copy(mode = it) } }
                Spacer(Modifier.height(10.dp))
                Segmented(
                    listOf(SurfaceStyle.TONAL to "Tonal", SurfaceStyle.FRAMED to "Framed"),
                    style.surface,
                    Modifier.fillMaxWidth(),
                ) { Settings.updateStyle { s -> s.copy(surface = it) } }
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Accent.entries.forEach { a ->
                        val on = a == style.accent
                        val swatchColor = if (style.mode == ThemeMode.DAY && a == Accent.WHITE) Color(0xFF16181B) else Color(a.argb)
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, if (on) p.fg else Color.Transparent, CircleShape)
                                    .padding(4.dp)
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .semantics { contentDescription = "${a.label} accent" }
                                    .clickable {
                                        Haptics.play(view, Touch.DETENT)
                                        Settings.updateStyle { it.copy(accent = a) }
                                    },
                            )
                            Label(a.label, color = if (on) p.fg else p.muted, size = 9.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Hairline()
                SettingRow("Full-screen tools", "Hide system bars in Scale, Level, Compass, Sun & Trail") {
                    DotSwitch(style.fullScreenTools, "Full-screen tools") { v ->
                        Settings.updateStyle { it.copy(fullScreenTools = v) }
                    }
                }
                Hairline()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            Haptics.play(view, Touch.CLICK)
                            onStyle()
                        }
                        .padding(top = 12.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Title("Dials, typography & touch")
                        Label("${style.numerals.name} · ${style.rings.name} · ${style.feel.name} TOUCH")
                    }
                    Icon(Icons.Next, null, tint = p.muted, modifier = Modifier.size(16.dp))
                }
            }

            // ── EDGE PANEL ──
            Label("EDGE PANEL", Modifier.padding(top = 8.dp))
            Card {
                SettingRow(
                    "Edge panel",
                    if (panel.enabled) "Swipe from the ${panel.side.name.lowercase()} edge · ${panel.tools.size} tools" else "Off",
                ) {
                    DotSwitch(panel.enabled, "Edge panel", onPanelToggle)
                }
                Hairline()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            Haptics.play(view, Touch.CLICK)
                            onPanel()
                        }
                        .padding(top = 12.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Title("Customise handle, size & tools")
                        Label("${panel.width}×${panel.height} DP · ${panel.side.name} EDGE")
                    }
                    Icon(Icons.Next, null, tint = p.muted, modifier = Modifier.size(16.dp))
                }
            }

            // ── GLYPH 4A ──
            Label("GLYPH 4A", Modifier.padding(top = 8.dp))
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (glyphSupported && glyphEnabled) p.accent else p.dim),
                    )
                    Spacer(Modifier.width(8.dp))
                    Label(
                        if (glyphSupported) "PHONE (4A) · DEVICE_25111 READY" else "PHONE (4A) GLYPH BAR · STANDBY",
                        color = if (glyphSupported) p.accent else p.muted,
                    )
                }
                Spacer(Modifier.height(6.dp))
                SettingRow("Glyph Bar feedback", "Field, Seismo, Whistle & Emergency Buzzer A1–A6") {
                    DotSwitch(glyphEnabled, "Glyph Bar") { GlyphBridge.setEnabled(it) }
                }
                if (glyphEnabled) {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Title("Brightness", Modifier.weight(1f))
                        Label("${(glyphBrightness * 100).roundToInt()}%")
                    }
                    Spacer(Modifier.height(6.dp))
                    DotSlider(
                        value = (glyphBrightness - 0.15f) / 0.85f,
                        onChange = { f -> GlyphBridge.setBrightness(0.15f + f * 0.85f) },
                        steps = 17,
                        description = "Glyph brightness",
                    )
                    Spacer(Modifier.height(10.dp))
                    DotButton("Pulse A1–A6", Modifier.fillMaxWidth(), touch = Touch.CONFIRM) {
                        scope.launch {
                            GlyphBridge.fillZones(6)
                            delay(450L)
                            GlyphBridge.off()
                        }
                    }
                }
            }

            // ── CALIBRATION & SYSTEM ──
            Label("CALIBRATION & SYSTEM", Modifier.padding(top = 8.dp))
            Card {
                SettingRow("Tuner reference", "A4 = $a4 Hz") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DotButton("", icon = Icons.Minus, touch = Touch.TICK) { Settings.setA4(a4 - 1) }
                        DotButton("", icon = Icons.Plus, touch = Touch.TICK) { Settings.setA4(a4 + 1) }
                        if (a4 != 440) DotButton("440", touch = Touch.DETENT) { Settings.setA4(440) }
                    }
                }
                Hairline()
                SettingRow(
                    "Sound meter offset",
                    "${if (soundOffset >= 0f) "+" else "−"}${abs(soundOffset).roundToInt()} dB",
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DotButton("", icon = Icons.Minus, touch = Touch.TICK) { Settings.setSoundOffset((soundOffset - 1f).coerceIn(-20f, 20f)) }
                        DotButton("", icon = Icons.Plus, touch = Touch.TICK) { Settings.setSoundOffset((soundOffset + 1f).coerceIn(-20f, 20f)) }
                        if (soundOffset != 0f) DotButton("0", touch = Touch.DETENT) { Settings.setSoundOffset(0f) }
                    }
                }
                Hairline()
                SettingRow("Scale calibration", "${(rulerScale * 100).roundToInt()}%") {
                    DotButton("Reset", enabled = abs(rulerScale - 1f) > 0.0005f, touch = Touch.DETENT) {
                        Settings.setRulerScale(1f)
                    }
                }
                Hairline()
                SettingRow("Compass true north", if (compassLocked != null) "Locked on ${pad3(compassLocked!!)}°" else "${places.size} saved spots") {
                    DotSwitch(trueNorth, "True north") { Settings.setTrueNorth(it) }
                }
                if (compassLocked != null) {
                    Spacer(Modifier.height(6.dp))
                    DotButton("Clear locked bearing (${pad3(compassLocked!!)}°)", Modifier.fillMaxWidth()) {
                        Settings.setCompassLocked(null)
                    }
                }
            }

            Card {
                SettingRow("Display over apps", if (canDraw) "Allowed" else "Needed for Edge Panel") {
                    if (canDraw) {
                        Label("OK", color = p.accent)
                    } else {
                        DotButton("Open") {
                            try {
                                context.startActivity(
                                    Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
                Hairline()
                SettingRow("Location", if (locationGranted) "Allowed" else "GPS, Trail, Sun & True North") {
                    if (locationGranted) {
                        Label("OK", color = p.accent)
                    } else {
                        DotButton("Allow") {
                            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }
                    }
                }
                Hairline()
                SettingRow("Microphone", if (micGranted) "Allowed" else "Sound meter & Tuner") {
                    if (micGranted) {
                        Label("OK", color = p.accent)
                    } else {
                        DotButton("Allow") {
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO))
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
