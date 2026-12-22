package app.dottools.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.PanelConfig
import app.dottools.data.Settings
import app.dottools.data.Side
import app.dottools.data.Thickness
import app.dottools.data.ToolId
import app.dottools.sensors.PermissionTick
import app.dottools.sensors.rememberGranted
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotSlider
import app.dottools.ui.DotSwitch
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.ScreenHeader
import app.dottools.ui.Segmented
import app.dottools.ui.SettingRow
import app.dottools.ui.Title
import app.dottools.ui.Touch
import kotlin.math.roundToInt

@Composable
fun PanelSettingsScreen(
    onBack: () -> Unit,
    requestPermissions: (Array<String>) -> Unit,
    onPanelToggle: (Boolean) -> Unit,
    onPillToggle: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val cfg by Settings.panel.collectAsState()
    val pillCfg by Settings.pill.collectAsState()
    val tick = PermissionTick.value
    val canDraw = remember(tick) { Settings.canDrawOverlays(context) }
    val location = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val mic = rememberGranted(Manifest.permission.RECORD_AUDIO)

    fun update(f: (PanelConfig) -> PanelConfig) = Settings.updatePanel(f)

    Column(Modifier.fillMaxSize().background(p.bg).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("OVERLAYS", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PanelPreview(cfg)
            Card {
                SettingRow("Edge panel", if (cfg.enabled) "Swipe in from the handle over any app" else "Off") {
                    DotSwitch(cfg.enabled, "Edge panel", onPanelToggle)
                }
                SettingRow("Dot Pill · Stash & Portal", if (pillCfg.enabled) "Drop text, images & files around the punch-hole" else "Off") {
                    DotSwitch(pillCfg.enabled, "Dot Pill", onPillToggle)
                }
            }
            if ((cfg.enabled || pillCfg.enabled) && !canDraw) {
                Card(Modifier.border(1.dp, p.accent, app.dottools.ui.Corner)) {
                    Body("Let Dot Tools appear over other apps, so the Dot Pill and Edge panel work anywhere.", size = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    DotButton("Open the setting", primary = true) {
                        context.startActivity(
                            Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }

            Label("DOT PILL", Modifier.padding(top = 8.dp))
            Card {
                Control("Punch-hole offset", "${if (pillCfg.yOffsetDp >= 0) "+" else ""}${pillCfg.yOffsetDp} dp") {
                    DotSlider(
                        value = (pillCfg.yOffsetDp + 12f) / 36f,
                        onChange = { f -> Settings.updatePill { it.copy(yOffsetDp = (-12 + f * 36).roundToInt()) } },
                        steps = 36,
                        description = "Dot Pill vertical offset",
                    )
                }
                SettingRow("Hide Pill in landscape", "Stays out of the way in full-screen videos and games") {
                    DotSwitch(pillCfg.hideInLandscape, "Hide Pill in landscape") { v ->
                        Settings.updatePill { it.copy(hideInLandscape = v) }
                    }
                }
            }

            Label("HANDLE", Modifier.padding(top = 8.dp))
            Card {
                Control("Side") {
                    Segmented(listOf(Side.LEFT to "Left", Side.RIGHT to "Right"), cfg.side, Modifier.fillMaxWidth()) { s -> update { it.copy(side = s) } }
                }
                Control("Position", "${(cfg.handleY * 100).roundToInt()}% down") {
                    DotSlider((cfg.handleY - 0.1f) / 0.8f, { f -> update { it.copy(handleY = 0.1f + f * 0.8f) } }, steps = 16, description = "Handle position")
                }
                Control("Length", "${cfg.handleLength} dp") {
                    DotSlider((cfg.handleLength - 60f) / 140f, { f -> update { it.copy(handleLength = (60 + f * 140).roundToInt()) } }, steps = 14, description = "Handle length")
                }
                Control("Thickness") {
                    Segmented(
                        listOf(Thickness.THIN to "Thin", Thickness.REGULAR to "Regular", Thickness.BOLD to "Bold"),
                        cfg.thickness,
                        Modifier.fillMaxWidth(),
                    ) { t -> update { it.copy(thickness = t) } }
                }
                Control("Resting visibility", "${(cfg.idleAlpha * 100).roundToInt()}%") {
                    DotSlider((cfg.idleAlpha - 0.05f) / 0.85f, { f -> update { it.copy(idleAlpha = 0.05f + f * 0.85f) } }, steps = 17, description = "Handle visibility")
                }
            }

            Label("PANEL", Modifier.padding(top = 8.dp))
            Card {
                Control("Width", "${cfg.width} dp") {
                    DotSlider((cfg.width - 240f) / 120f, { f -> update { it.copy(width = (240 + f * 120).roundToInt()) } }, steps = 12, description = "Panel width")
                }
                Control("Height", "${cfg.height} dp") {
                    DotSlider((cfg.height - 280f) / 240f, { f -> update { it.copy(height = (280 + f * 240).roundToInt()) } }, steps = 12, description = "Panel height")
                }
            }

            Label("TOOLS IN THE PANEL", Modifier.padding(top = 8.dp))
            Body("The panel shows one tool at a time. Pick another from the button at its top. Tap a dot to add or remove a tool, arrows set the order, and Full gives a tool the whole height of the screen.", color = p.muted, size = 13.sp)
            Card {
                val included = cfg.tools
                val all = included + ToolId.entries.filter { it !in included }
                all.forEachIndexed { row, id ->
                    if (row > 0) Spacer(Modifier.height(4.dp))
                    val on = id in included
                    val index = included.indexOf(id)
                    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (on && included.size == 1) {
                                        Haptics.play(view, Touch.REJECT)
                                    } else {
                                        Haptics.play(view, Touch.DETENT)
                                        update { c -> c.copy(tools = if (on) c.tools - id else c.tools + id) }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(if (on) p.accent else p.bg)
                                    .border(1.5.dp, if (on) p.accent else p.muted, CircleShape),
                            )
                        }
                        Icon(Icons.of(id), null, tint = if (on) p.fg else p.muted, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Title(id.title, Modifier.weight(1f), color = if (on) p.fg else p.muted)
                        if (on) {
                            FullChip(id in cfg.tall, id.title) {
                                update { c -> c.copy(tall = if (id in c.tall) c.tall - id else c.tall + id) }
                            }
                            Arrow(Icons.Up, "Move ${id.title} up", enabled = index > 0) {
                                update { c -> c.copy(tools = c.tools.toMutableList().apply { add(index - 1, removeAt(index)) }) }
                            }
                            Arrow(Icons.Down, "Move ${id.title} down", enabled = index < included.size - 1) {
                                update { c -> c.copy(tools = c.tools.toMutableList().apply { add(index + 1, removeAt(index)) }) }
                            }
                        }
                    }
                }
            }

            Label("BEHAVIOUR", Modifier.padding(top = 8.dp))
            Card {
                SettingRow("Tick when you touch the handle") {
                    DotSwitch(cfg.touchTick, "Tick on touch") { v -> update { it.copy(touchTick = v) } }
                }
                SettingRow("Hold the handle for the torch", "Long-press turns the torch on or off without opening the panel") {
                    DotSwitch(cfg.holdForTorch, "Hold for torch") { v -> update { it.copy(holdForTorch = v) } }
                }
                SettingRow("Hide in landscape", "Out of the way for videos and games") {
                    DotSwitch(cfg.hideInLandscape, "Hide in landscape") { v -> update { it.copy(hideInLandscape = v) } }
                }
            }

            if (!location || !mic) {
                Label("IN THE PANEL", Modifier.padding(top = 8.dp))
                Card {
                    if (!location) {
                        SettingRow("GPS and true north", "Allow location so these work in the panel too") {
                            DotButton("Allow") { requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
                        }
                    }
                    if (!mic) {
                        SettingRow("Sound meter", "Allow the microphone so it works in the panel too") {
                            DotButton("Allow") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) }
                        }
                    }
                }
            }

            Body(
                "Android lets an app keep up to 200 dp of each screen edge free from the Back swipe. The handle stays inside that, so Back still works everywhere else on that edge.",
                color = p.muted, size = 13.sp, modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
            )
        }
    }
}

@Composable
private fun Control(title: String, value: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(title, Modifier.weight(1f))
            if (value != null) Label(value)
        }
        content()
    }
}

/** Full height for this tool in the panel: it runs the whole height of the screen, flush with the edge. */
@Composable
private fun FullChip(on: Boolean, title: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    Box(
        Modifier
            .padding(horizontal = 2.dp)
            .height(30.dp)
            .clip(app.dottools.ui.SmallCorner)
            .background(if (on) p.accent else p.bg)
            .border(1.dp, if (on) p.accent else p.line, app.dottools.ui.SmallCorner)
            .clickable {
                Haptics.play(view, Touch.DETENT)
                onClick()
            }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Label("Full", color = if (on) p.onAccent else p.muted, size = 9.sp)
    }
}

@Composable
private fun Arrow(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    Box(
        Modifier
            .size(44.dp)
            .alpha(if (enabled) 1f else 0.3f)
            .clip(CircleShape)
            .clickable(enabled = enabled) {
                Haptics.play(view, Touch.TICK)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = p.fg, modifier = Modifier.size(18.dp))
    }
}

/** A small phone that shows where the handle and panel sit, as you change them. */
@Composable
private fun PanelPreview(cfg: PanelConfig) {
    val p = LocalPalette.current
    val screenH = LocalConfiguration.current.screenHeightDp.toFloat().coerceAtLeast(500f)
    val screenW = LocalConfiguration.current.screenWidthDp.toFloat().coerceAtLeast(300f)
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(width = 132.dp, height = (132f * screenH / screenW).dp)) {
            val k = size.width / screenW
            val corner = CornerRadius(14.dp.toPx())
            drawRoundRect(p.surface, cornerRadius = corner)
            drawRoundRect(p.line, cornerRadius = corner, style = Stroke(1.dp.toPx()))
            val right = cfg.side == Side.RIGHT
            // Panel ghost.
            val pw = cfg.width * k
            val ph = cfg.height * k
            val py = (cfg.handleY * size.height - ph / 2f).coerceIn(10.dp.toPx(), maxOf(10.dp.toPx(), size.height - ph - 10.dp.toPx()))
            val px = if (right) size.width - pw - 4.dp.toPx() else 4.dp.toPx()
            drawRoundRect(
                p.accent.copy(alpha = 0.5f), topLeft = Offset(px, py), size = Size(pw, ph),
                cornerRadius = CornerRadius(6.dp.toPx()),
                style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
            )
            // Handle.
            val len = cfg.handleLength * k
            val hy = cfg.handleY * size.height
            val hx = if (right) size.width - 3.dp.toPx() else 3.dp.toPx()
            val r = (cfg.thickness.dp * k).coerceAtLeast(1.2f)
            var y = hy - len / 2f
            while (y <= hy + len / 2f) {
                drawCircle(p.fg.copy(alpha = 0.3f + cfg.idleAlpha * 0.7f), r, Offset(hx, y))
                y += r * 2.6f
            }
        }
    }
}
