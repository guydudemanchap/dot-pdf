package app.glyph4a.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.data.AudioChannel
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.HapticPunch
import app.glyph4a.data.LowCooldown
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphHaptics
import app.glyph4a.hardware.HapticCue
import app.glyph4a.service.GlyphMonitorService
import app.glyph4a.ui.ChoiceChipsRow
import app.glyph4a.ui.GeistSans
import app.glyph4a.ui.GlyphIcons
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.MonoTelemetryStyle
import app.glyph4a.ui.SectionLabel
import app.glyph4a.ui.SheetHeader
import app.glyph4a.ui.SwissButton
import app.glyph4a.ui.SwissCard
import app.glyph4a.ui.SwissSliderRow
import app.glyph4a.ui.SwissSwitchRow
import kotlin.math.roundToInt

/**
 * Global Hardware & Studio Settings Sheet (accessible from the subtle gear icon in Home header).
 */
@Composable
fun SettingsSheet(
    config: GlyphConfig,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(GlyphPrefs.exportProfileJson().toByteArray(Charsets.UTF_8))
                }
                true
            }.getOrDefault(false)
            statusMsg = if (ok) "Exported profile JSON" else "Export failed"
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val raw = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            val ok = raw != null && GlyphPrefs.importProfileJson(raw)
            if (ok) GlyphMonitorService.sync(context)
            statusMsg = if (ok) "Imported full profile" else "Invalid profile JSON"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Settings",
            subtitle = "Master Phone (4a) hardware luminance, Night Dim schedule, audio channel, X-axis haptics, and profile backup.",
            onBack = onBack,
        )

        SectionLabel("Audio & Haptics")
        SwissCard {
            Text(text = "Audio output channel", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Media or Alarm keeps cues full-bodied even when ringer volume is low.",
                color = GlyphTokens.Subtle,
                fontFamily = GeistSans,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = AudioChannel.entries,
                selected = config.audioChannel,
                labelOf = { it.label },
                onSelect = { ch -> GlyphPrefs.update { it.copy(audioChannel = ch) } },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Global X-axis haptic punch", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = HapticPunch.entries,
                selected = config.globalHapticPunch,
                labelOf = { it.label },
                onSelect = { punch ->
                    GlyphPrefs.update { it.copy(globalHapticPunch = punch) }
                    GlyphHaptics.play(HapticCue.CLICK, punch)
                },
            )
            Spacer(Modifier.height(14.dp))
            SwissSwitchRow(
                title = "Respect Do Not Disturb",
                subtitle = "Suppresses audio chimes and haptics whenever Android DND is active.",
                checked = config.respectDnd,
                onCheckedChange = { dnd -> GlyphPrefs.update { it.copy(respectDnd = dnd) } },
            )
        }

        SectionLabel("Luminance & Night Dim")
        SwissCard {
            SwissSliderRow(
                label = "Master Brightness Cap",
                valueText = "${config.masterBrightnessCapPct}% (${GlyphEngine.effectiveMaxHwLight(config)}/4000)",
                value = config.masterBrightnessCapPct.toFloat(),
                valueRange = 15f..100f,
                onValueChange = { v -> GlyphPrefs.update { it.copy(masterBrightnessCapPct = v.roundToInt()) } },
            )
            Spacer(Modifier.height(10.dp))
            SwissSwitchRow(
                title = "Night Dim Schedule",
                subtitle = "Caps peak L5 luminance during sleep hours so 3,500-nit LEDs stay bedside-gentle.",
                checked = config.nightDimEnabled,
                onCheckedChange = { en -> GlyphPrefs.update { it.copy(nightDimEnabled = en) } },
            )
            if (config.nightDimEnabled) {
                Spacer(Modifier.height(12.dp))
                Text(text = "Start hour", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                ChoiceChipsRow(
                    items = listOf(20, 21, 22, 23, 0),
                    selected = config.nightDimStartHour,
                    labelOf = { "${it.toString().padStart(2, '0')}:00" },
                    onSelect = { h -> GlyphPrefs.update { it.copy(nightDimStartHour = h) } },
                )
                Spacer(Modifier.height(10.dp))
                Text(text = "End hour", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                ChoiceChipsRow(
                    items = listOf(5, 6, 7, 8, 9),
                    selected = config.nightDimEndHour,
                    labelOf = { "${it.toString().padStart(2, '0')}:00" },
                    onSelect = { h -> GlyphPrefs.update { it.copy(nightDimEndHour = h) } },
                )
                Spacer(Modifier.height(12.dp))
                SwissSliderRow(
                    label = "Night Peak Cap (L5)",
                    valueText = "${config.nightDimMaxHwLight} / 4000",
                    value = config.nightDimMaxHwLight.toFloat(),
                    valueRange = 280f..2000f,
                    onValueChange = { v -> GlyphPrefs.update { it.copy(nightDimMaxHwLight = (v / 20f).roundToInt() * 20) } },
                )
            }
        }

        SectionLabel("Alerts & Cooldown")
        SwissCard {
            Text(text = "Low Battery Repeat Cooldown", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = LowCooldown.entries,
                selected = config.lowBatteryCooldown,
                labelOf = { it.label },
                onSelect = { cd -> GlyphPrefs.update { it.copy(lowBatteryCooldown = cd) } },
            )
        }

        SectionLabel("Full Profile Backup (JSON)")
        SwissCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SwissButton(
                    text = "Export File",
                    primaryWhite = true,
                    onClick = { exportFileLauncher.launch("glyph4a-profile.json") },
                    modifier = Modifier.weight(1f),
                )
                SwissButton(
                    text = "Import File",
                    onClick = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SwissButton(
                    text = "Copy JSON",
                    icon = GlyphIcons.Copy,
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Glyph4aProfile", GlyphPrefs.exportProfileJson()))
                        statusMsg = "Copied full profile JSON to clipboard"
                    },
                    modifier = Modifier.weight(1f),
                )
                SwissButton(
                    text = "Paste JSON",
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                        val ok = !clip.isNullOrBlank() && GlyphPrefs.importProfileJson(clip)
                        if (ok) GlyphMonitorService.sync(context)
                        statusMsg = if (ok) "Restored profile from clipboard" else "Clipboard has no valid profile JSON"
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            statusMsg?.let { msg ->
                Spacer(Modifier.height(10.dp))
                Text(text = msg, color = GlyphTokens.Muted, style = MonoTelemetryStyle.copy(fontSize = 11.sp))
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}
