package app.dottools.screens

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Accent
import app.dottools.data.Feel
import app.dottools.data.Ground
import app.dottools.data.Numerals
import app.dottools.data.Rings
import app.dottools.data.Settings
import app.dottools.data.SurfaceStyle
import app.dottools.data.ThemeMode
import app.dottools.sensors.rememberHeading
import app.dottools.tools.CompassDial
import app.dottools.tools.pad3
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotSlider
import app.dottools.ui.DotSwitch
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.ScreenHeader
import app.dottools.ui.Segmented
import app.dottools.ui.SettingRow
import app.dottools.ui.Title
import app.dottools.ui.Touch

@Composable
fun StyleScreen(onBack: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val style by Settings.style.collectAsState()
    val heading by rememberHeading()
    var sample by remember { mutableFloatStateOf(0.6f) }

    Column(Modifier.fillMaxSize().background(p.bg).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("STYLE", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Live preview: every change shows here and in every tool, the panel included.
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CompassDial(heading?.degrees ?: 47f, null, Modifier.size(150.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Label("PREVIEW")
                        Num("${pad3(heading?.degrees ?: 47f)}°", 40.sp)
                        Num("12.5", 22.sp, color = p.accent)
                    }
                }
                Spacer(Modifier.height(10.dp))
                DotSlider(sample, { sample = it }, steps = 20, description = "Sample slider")
            }

            Section("MODE") {
                Segmented(listOf(ThemeMode.NIGHT to "Night", ThemeMode.DAY to "Day"), style.mode, Modifier.fillMaxWidth()) { v ->
                    Settings.updateStyle { it.copy(mode = v) }
                }
            }
            Section("SURFACE") {
                Segmented(listOf(SurfaceStyle.TONAL to "Tonal", SurfaceStyle.FRAMED to "Framed"), style.surface, Modifier.fillMaxWidth()) { v ->
                    Settings.updateStyle { it.copy(surface = v) }
                }
            }
            Section("ACCENT") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Accent.entries.forEach { a ->
                        val on = a == style.accent
                        val swatchColor = if (style.mode == ThemeMode.DAY && a == Accent.WHITE) Color(0xFF16181B) else Color(a.argb)
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, if (on) p.fg else Color.Transparent, CircleShape)
                                    .padding(5.dp)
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
            }
            Section("NUMBERS") {
                Segmented(listOf(Numerals.DOTS to "Dot matrix", Numerals.PLAIN to "Plain"), style.numerals, Modifier.fillMaxWidth()) { v ->
                    Settings.updateStyle { it.copy(numerals = v) }
                }
            }
            Section("RINGS AND SCALES") {
                Segmented(listOf(Rings.DOTS to "Dots", Rings.LINES to "Lines"), style.rings, Modifier.fillMaxWidth()) { v ->
                    Settings.updateStyle { it.copy(rings = v) }
                }
            }
            if (style.mode == ThemeMode.NIGHT) {
                Section("GROUND") {
                    Segmented(listOf(Ground.BLACK to "Black", Ground.CHARCOAL to "Charcoal"), style.ground, Modifier.fillMaxWidth()) { v ->
                        Settings.updateStyle { it.copy(ground = v) }
                    }
                }
            }
            Section("LABELS ON DIALS") {
                Segmented(listOf(true to "Full", false to "Minimal"), style.fullLabels, Modifier.fillMaxWidth()) { v ->
                    Settings.updateStyle { it.copy(fullLabels = v) }
                }
            }
            Card {
                SettingRow("Full-screen tools", "Hide system bars in Scale, Level, Compass, Sun & Trail") {
                    DotSwitch(style.fullScreenTools, "Full-screen tools") { v ->
                        Settings.updateStyle { it.copy(fullScreenTools = v) }
                    }
                }
            }
            Section("TOUCH") {
                Segmented(listOf(Feel.OFF to "Off", Feel.SOFT to "Soft", Feel.FULL to "Full"), style.feel, Modifier.fillMaxWidth()) { v ->
                    Settings.updateStyle { it.copy(feel = v) }
                    Haptics.play(view, Touch.CONFIRM)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DotButton("Tick", Modifier.weight(1f), touch = Touch.TICK) {}
                    DotButton("Detent", Modifier.weight(1f), touch = Touch.DETENT) {}
                    DotButton("Click", Modifier.weight(1f), touch = Touch.CONFIRM) {}
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card {
        Title(title.lowercase().replaceFirstChar { it.uppercase() })
        Spacer(Modifier.height(10.dp))
        content()
    }
}
