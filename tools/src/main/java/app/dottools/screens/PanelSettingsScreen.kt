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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.dottools.data.QuickSlot
import app.dottools.data.Settings
import app.dottools.data.ShelfOpenMode
import app.dottools.data.Side
import app.dottools.data.Thickness
import app.dottools.data.ToolId
import app.dottools.sensors.PermissionTick
import app.dottools.sensors.rememberGranted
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
import kotlin.math.roundToInt

@Composable
fun PanelSettingsScreen(onBack: () -> Unit, requestPermissions: (Array<String>) -> Unit, onPanelToggle: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val cfg by Settings.panel.collectAsState()
    val tick = PermissionTick.value
    val canDraw = remember(tick) { Settings.canDrawOverlays(context) }
    val location = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val mic = rememberGranted(Manifest.permission.RECORD_AUDIO)
    var editingQuickIdx by remember { mutableStateOf<Int?>(null) }

    fun update(f: (PanelConfig) -> PanelConfig) = Settings.updatePanel(f)
    fun updateLayout(f: (PanelConfig) -> PanelConfig) {
        if (cfg.layoutLocked) {
            Haptics.play(view, Touch.REJECT)
            return
        }
        Settings.updatePanel(f)
    }
    val locked = cfg.layoutLocked
    val layoutAlpha = if (locked) 0.42f else 1f

    Column(Modifier.fillMaxSize().background(p.bg).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("EDGE SHELF", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PanelPreview(cfg)
            Card {
                SettingRow("Edge shelf", if (cfg.enabled) cfg.side.name else "OFF") {
                    DotSwitch(cfg.enabled, "Edge shelf", onPanelToggle)
                }
                Hairline()
                SettingRow("Layout lock", if (locked) "LOCKED" else "UNLOCKED") {
                    DotSwitch(locked, "Layout lock") { v ->
                        if (v) editingQuickIdx = null
                        update { it.copy(layoutLocked = v) }
                    }
                }
                Hairline()
                Box(Modifier.alpha(layoutAlpha)) {
                    Control("Open mode") {
                        Segmented(
                            ShelfOpenMode.entries.map { it to it.label },
                            cfg.openMode,
                            Modifier.fillMaxWidth(),
                        ) { m -> updateLayout { it.copy(openMode = m) } }
                    }
                }
            }
            if (cfg.enabled && !canDraw) {
                Card(Modifier.border(1.dp, p.accent, app.dottools.ui.cardShape())) {
                    SettingRow("Overlay") {
                        DotButton("Allow", primary = true) {
                            runCatching {
                                context.startActivity(
                                    Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                    }
                }
            }

            // ── QUICK SHELF (2..5 SLOTS) ──
            Label("QUICK PILL · ${cfg.quickSlots.size}", Modifier.padding(top = 8.dp))
            Card(Modifier.alpha(layoutAlpha)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    cfg.quickSlots.forEachIndexed { idx, slot ->
                        val active = !locked && editingQuickIdx == idx
                        Box(
                            Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(CircleShape)
                                .background(if (active) p.accent else p.raise)
                                .clickable {
                                    if (locked) {
                                        Haptics.play(view, Touch.REJECT)
                                    } else {
                                        Haptics.play(view, Touch.DETENT)
                                        editingQuickIdx = if (active) null else idx
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.ofSlot(slot), slot.title, tint = if (active) p.onAccent else p.fg, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (cfg.quickSlots.size < 5) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(p.raise)
                                .clickable {
                                    if (locked) {
                                        Haptics.play(view, Touch.REJECT)
                                    } else {
                                        Haptics.play(view, Touch.DETENT)
                                        val unused = QuickSlot.allChoices.firstOrNull { it !in cfg.quickSlots } ?: QuickSlot.Tool(ToolId.COMPASS)
                                        updateLayout { c -> c.copy(quickSlots = (c.quickSlots + unused).take(5)) }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Plus, "Add slot", tint = p.accent, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (cfg.quickSlots.size > 2) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(p.raise)
                                .clickable {
                                    if (locked) {
                                        Haptics.play(view, Touch.REJECT)
                                    } else {
                                        Haptics.play(view, Touch.TICK)
                                        editingQuickIdx = null
                                        updateLayout { c -> c.copy(quickSlots = c.quickSlots.dropLast(1)) }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Minus, "Remove slot", tint = p.muted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                val idx = if (locked) null else editingQuickIdx
                if (idx != null && idx in cfg.quickSlots.indices) {
                    Spacer(Modifier.height(12.dp))
                    Hairline()
                    Spacer(Modifier.height(10.dp))
                    QuickSlot.allChoices.chunked(6).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { slot ->
                                val on = cfg.quickSlots[idx] == slot
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(42.dp)
                                        .clip(CircleShape)
                                        .background(if (on) p.accent else p.raise)
                                        .clickable {
                                            Haptics.play(view, Touch.DETENT)
                                            updateLayout { c ->
                                                val next = c.quickSlots.toMutableList()
                                                next[idx] = slot
                                                c.copy(quickSlots = next)
                                            }
                                            editingQuickIdx = null
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.ofSlot(slot), slot.title, tint = if (on) p.onAccent else p.fg, modifier = Modifier.size(18.dp))
                                }
                            }
                            repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }

            // ── EXPANDED MODULES ──
            Label("EXPANDED MODULES", Modifier.padding(top = 8.dp))
            Card(Modifier.alpha(layoutAlpha)) {
                SettingRow("Telemetry strip") {
                    DotSwitch(cfg.showTelemetry, "Telemetry strip") { v -> updateLayout { it.copy(showTelemetry = v) } }
                }
                Hairline()
                SettingRow("Glyph A1–A6 strip") {
                    DotSwitch(cfg.showGlyphStrip, "Glyph strip") { v -> updateLayout { it.copy(showGlyphStrip = v) } }
                }
                Hairline()
                SettingRow("Buzzer & Scan row") {
                    DotSwitch(cfg.showActionRow, "Action row") { v -> updateLayout { it.copy(showActionRow = v) } }
                }
            }

            Label("HANDLE", Modifier.padding(top = 8.dp))
            Card(Modifier.alpha(layoutAlpha)) {
                Control("Side") {
                    Segmented(listOf(Side.LEFT to "Left", Side.RIGHT to "Right"), cfg.side, Modifier.fillMaxWidth()) { s -> updateLayout { it.copy(side = s) } }
                }
                Control("Position", "${(cfg.handleY * 100).roundToInt()}%") {
                    DotSlider((cfg.handleY - 0.1f) / 0.8f, { f -> updateLayout { it.copy(handleY = 0.1f + f * 0.8f) } }, steps = 16, description = "Handle position")
                }
                Control("Length", "${cfg.handleLength} DP") {
                    DotSlider((cfg.handleLength - 60f) / 140f, { f -> updateLayout { it.copy(handleLength = (60 + f * 140).roundToInt()) } }, steps = 14, description = "Handle length")
                }
                Control("Thickness") {
                    Segmented(
                        listOf(Thickness.THIN to "Thin", Thickness.REGULAR to "Regular", Thickness.BOLD to "Bold"),
                        cfg.thickness,
                        Modifier.fillMaxWidth(),
                    ) { t -> updateLayout { it.copy(thickness = t) } }
                }
                Control("Opacity", "${(cfg.idleAlpha * 100).roundToInt()}%") {
                    DotSlider((cfg.idleAlpha - 0.05f) / 0.85f, { f -> updateLayout { it.copy(idleAlpha = 0.05f + f * 0.85f) } }, steps = 17, description = "Handle opacity")
                }
            }

            Label("DRAWER", Modifier.padding(top = 8.dp))
            Card(Modifier.alpha(layoutAlpha)) {
                Control("Width", "${cfg.width} DP") {
                    DotSlider((cfg.width - 240f) / 120f, { f -> updateLayout { it.copy(width = (240 + f * 120).roundToInt()) } }, steps = 12, description = "Drawer width")
                }
                Control("Height", "${cfg.height} DP") {
                    DotSlider((cfg.height - 280f) / 240f, { f -> updateLayout { it.copy(height = (280 + f * 240).roundToInt()) } }, steps = 12, description = "Drawer height")
                }
            }

            Label("PINNED TOOLS", Modifier.padding(top = 8.dp))
            Card(Modifier.alpha(layoutAlpha)) {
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
                                    if (locked || (on && included.size == 1)) {
                                        Haptics.play(view, Touch.REJECT)
                                    } else {
                                        Haptics.play(view, Touch.DETENT)
                                        updateLayout { c -> c.copy(tools = if (on) c.tools - id else c.tools + id) }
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
                            FullChip(id in cfg.tall) {
                                updateLayout { c -> c.copy(tall = if (id in c.tall) c.tall - id else c.tall + id) }
                            }
                            Arrow(Icons.Up, "Move up", enabled = !locked && index > 0) {
                                updateLayout { c -> c.copy(tools = c.tools.toMutableList().apply { add(index - 1, removeAt(index)) }) }
                            }
                            Arrow(Icons.Down, "Move down", enabled = !locked && index < included.size - 1) {
                                updateLayout { c -> c.copy(tools = c.tools.toMutableList().apply { add(index + 1, removeAt(index)) }) }
                            }
                        }
                    }
                }
            }

            Label("BEHAVIOUR", Modifier.padding(top = 8.dp))
            Card {
                SettingRow("Touch tick") {
                    DotSwitch(cfg.touchTick, "Touch tick") { v -> update { it.copy(touchTick = v) } }
                }
                SettingRow("Hold for torch") {
                    DotSwitch(cfg.holdForTorch, "Hold for torch") { v -> update { it.copy(holdForTorch = v) } }
                }
                SettingRow("Hide in landscape") {
                    DotSwitch(cfg.hideInLandscape, "Hide in landscape") { v -> update { it.copy(hideInLandscape = v) } }
                }
            }

            if (!location || !mic) {
                Card {
                    if (!location) {
                        SettingRow("Location") {
                            DotButton("Allow") { requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
                        }
                    }
                    if (!mic) {
                        SettingRow("Microphone") {
                            DotButton("Allow") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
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

@Composable
private fun FullChip(on: Boolean, onClick: () -> Unit) {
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
        Label("FULL", color = if (on) p.onAccent else p.muted, size = 9.sp)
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
            val pw = cfg.width * k
            val ph = cfg.height * k
            val py = (cfg.handleY * size.height - ph / 2f).coerceIn(10.dp.toPx(), maxOf(10.dp.toPx(), size.height - ph - 10.dp.toPx()))
            val px = if (right) size.width - pw - 4.dp.toPx() else 4.dp.toPx()
            drawRoundRect(
                p.accent.copy(alpha = 0.5f), topLeft = Offset(px, py), size = Size(pw, ph),
                cornerRadius = CornerRadius(6.dp.toPx()),
                style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
            )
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
