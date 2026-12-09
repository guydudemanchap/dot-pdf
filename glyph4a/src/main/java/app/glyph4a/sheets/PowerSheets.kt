package app.glyph4a.sheets

import android.os.SystemClock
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.core.CeilingFinalePattern
import app.glyph4a.core.ChargeFillPattern
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphPatterns
import app.glyph4a.core.GlyphStep
import app.glyph4a.core.LowBatteryPattern
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.service.GlyphMonitorService
import app.glyph4a.ui.ChoiceChipsRow
import app.glyph4a.ui.FineTuneCard
import app.glyph4a.ui.GeistSans
import app.glyph4a.ui.GlyphIcons
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.MonoTelemetryStyle
import app.glyph4a.ui.PatternRadioList
import app.glyph4a.ui.SectionLabel
import app.glyph4a.ui.SheetHeader
import app.glyph4a.ui.SoundPickerRow
import app.glyph4a.ui.SwissButton
import app.glyph4a.ui.SwissCard
import app.glyph4a.ui.SwissSliderRow
import app.glyph4a.ui.SwissSwitchRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

// ------------------------------------------------------------------ 1. Charge & Ceiling Finale

@Composable
fun ChargeCeilingSheet(
    config: GlyphConfig,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val battery by GlyphMonitorService.telemetry.collectAsState()
    var simPct by remember { mutableIntStateOf(battery.pct.coerceIn(15, 95)) }

    DisposableEffect(Unit) {
        GlyphMonitorService.refreshSnapshot(context)
        onDispose { GlyphEngine.releaseIfOwner(GlyphOwner.PREVIEW) }
    }

    fun previewKineticModulator(pattern: ChargeFillPattern) {
        // 30 fps 12-bit kinetic charging preview — strictly 100% SILENT
        val capPct = config.tuningFor(EventSlot.CEILING_FINALE).brightnessCapPct
        GlyphEngine.runExclusive(GlyphOwner.PREVIEW, "${pattern.label} · ${simPct}%") {
            val start = SystemClock.elapsedRealtime()
            val durationMs = 3600L
            while (coroutineContext.isActive) {
                val elapsed = SystemClock.elapsedRealtime() - start
                if (elapsed >= durationMs) break
                val t = elapsed / 1000f
                val hw = GlyphPatterns.chargeFillHwFrame(
                    pattern = pattern,
                    batteryPct = simPct.toFloat(),
                    watts = 36f,
                    tempC = 34f,
                    timeSec = t,
                    ceilingPct = config.chargeCeilingPct,
                    scaleMode = config.chargeScaleMode,
                )
                GlyphEngine.pushLiveHwFrame(GlyphOwner.PREVIEW, hw, "${pattern.label} · ${simPct}%", eventCapPct = capPct)
                delay(33L)
            }
        }
    }

    fun triggerFinale(pattern: CeilingFinalePattern = config.ceilingFinalePattern, ignoreCustom: Boolean = false) {
        val custom = if (ignoreCustom) null else config.savedCustomSlotFor(EventSlot.CEILING_FINALE)
        val seq = if (custom != null) {
            GlyphPatterns.composerSlotToSteps(custom, GlyphStep.Cue.FINALE_SLAM)
        } else {
            GlyphPatterns.ceilingFinaleSequence(pattern)
        }
        val title = custom?.let { "Custom · ${it.name}" } ?: "Finale · ${pattern.label}"
        GlyphEngine.playEventSequence(
            owner = GlyphOwner.CEILING_FINALE,
            label = title,
            steps = seq,
            slot = EventSlot.CEILING_FINALE,
            force = true,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(
            title = "Charge & Ceiling",
            subtitle = "Silent 30 fps 12-bit charging modulators with a tri-sensory finale at your ceiling.",
            onBack = onBack,
        )

        // 1. Primary Enable, Ceiling & Live Preview Level
        SwissCard {
            SwissSwitchRow(
                title = "Charge & Ceiling monitor",
                subtitle = "Battery ${battery.pct}% · Silent while charging",
                checked = config.chargeEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(chargeEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Charge ceiling", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(80, 85, 90, 95, 100),
                selected = config.chargeCeilingPct,
                labelOf = { "$it%" },
                onSelect = { pct -> GlyphPrefs.update { it.copy(chargeCeilingPct = pct) } },
            )
            Spacer(Modifier.height(14.dp))
            SwissSliderRow(
                label = "Preview battery level",
                valueText = "$simPct%",
                value = simPct.toFloat(),
                valueRange = 5f..100f,
                onValueChange = { v -> simPct = v.roundToInt() },
            )
        }

        // 2. Primary Kinetic Charging Modulators (8 alive 12-bit modulators)
        SectionLabel("Kinetic Charging Modulators")
        SwissCard {
            PatternRadioList(
                items = ChargeFillPattern.entries,
                selected = config.chargeFillPattern,
                labelOf = { it.label },
                captionOf = { it.caption },
                onSelectAndPreview = { pattern ->
                    GlyphPrefs.update { it.copy(chargeFillPattern = pattern) }
                    previewKineticModulator(pattern)
                },
            )
        }

        // 3. Ceiling Finale Pattern + Primary Sound Row + Test Button
        SectionLabel("Ceiling Finale")
        SwissCard {
            PatternRadioList(
                items = CeilingFinalePattern.entries,
                selected = config.ceilingFinalePattern,
                labelOf = { it.label },
                onSelectAndPreview = { pattern ->
                    GlyphPrefs.update { it.copy(ceilingFinalePattern = pattern) }
                    GlyphPrefs.updateTuning(EventSlot.CEILING_FINALE) { it.copy(customPatternSlot = null) }
                    triggerFinale(pattern, ignoreCustom = true)
                },
            )
            Spacer(Modifier.height(14.dp))
            SwissButton(
                text = "Test Ceiling Finale",
                icon = GlyphIcons.Play,
                primaryWhite = true,
                onClick = { triggerFinale() },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SoundPickerRow(
            slot = EventSlot.CEILING_FINALE,
            sound = config.soundFor(EventSlot.CEILING_FINALE),
        )

        // 4. Collapsible Fine-Tune (collapsed by default)
        FineTuneCard(
            slot = EventSlot.CEILING_FINALE,
            config = config,
            allowCustomComposerPattern = true,
            showChargeScaleMode = true,
        )

        Spacer(Modifier.height(28.dp))
    }
}

// ------------------------------------------------------------------ 2. Low Battery

@Composable
fun LowBatterySheet(
    config: GlyphConfig,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val battery by GlyphMonitorService.telemetry.collectAsState()

    DisposableEffect(Unit) {
        GlyphMonitorService.refreshSnapshot(context)
        onDispose { GlyphEngine.releaseIfOwner(GlyphOwner.LOW_BATTERY) }
    }

    fun previewLow(pattern: LowBatteryPattern = config.lowBatteryPattern, ignoreCustom: Boolean = false) {
        val custom = if (ignoreCustom) null else config.savedCustomSlotFor(EventSlot.LOW_BATTERY)
        val seq = if (custom != null) {
            GlyphPatterns.composerSlotToSteps(custom, GlyphStep.Cue.DESK_KNOCK)
        } else {
            GlyphPatterns.lowBatterySequence(pattern)
        }
        val title = custom?.let { "Custom · ${it.name}" } ?: "Low · ${pattern.label}"
        GlyphEngine.playEventSequence(
            owner = GlyphOwner.LOW_BATTERY,
            label = title,
            steps = seq,
            slot = EventSlot.LOW_BATTERY,
            force = true,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(
            title = "Low Battery",
            subtitle = "Crisp bottom-zone A5–A6 warning with descending cues and X-axis desk-knock haptics.",
            onBack = onBack,
        )

        // 1. Primary Enable & Threshold
        SwissCard {
            SwissSwitchRow(
                title = "Low Battery alert",
                subtitle = "Current ${battery.pct}% · Cooldown: ${config.lowBatteryCooldown.label}",
                checked = config.lowBatteryEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(lowBatteryEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Alert threshold", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(20, 15, 10),
                selected = config.lowBatteryThresholdPct,
                labelOf = { "$it%" },
                onSelect = { pct -> GlyphPrefs.update { it.copy(lowBatteryThresholdPct = pct) } },
            )
        }

        // 2. Pattern Selector
        SectionLabel("Expression")
        SwissCard {
            PatternRadioList(
                items = LowBatteryPattern.entries,
                selected = config.lowBatteryPattern,
                labelOf = { it.label },
                onSelectAndPreview = { pattern ->
                    GlyphPrefs.update { it.copy(lowBatteryPattern = pattern) }
                    GlyphPrefs.updateTuning(EventSlot.LOW_BATTERY) { it.copy(customPatternSlot = null) }
                    previewLow(pattern, ignoreCustom = true)
                },
            )
            Spacer(Modifier.height(14.dp))
            SwissButton(
                text = "Preview Low Battery",
                icon = GlyphIcons.Play,
                primaryWhite = true,
                onClick = { previewLow() },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 3. Primary Sound Row
        SoundPickerRow(
            slot = EventSlot.LOW_BATTERY,
            sound = config.soundFor(EventSlot.LOW_BATTERY),
        )

        // 4. Collapsible Fine-Tune
        FineTuneCard(
            slot = EventSlot.LOW_BATTERY,
            config = config,
            allowCustomComposerPattern = true,
        )

        Spacer(Modifier.height(28.dp))
    }
}

// ------------------------------------------------------------------ 3. Autonomous Tool: Reverse Share (7.5 W)

@Composable
fun ReverseShareSheet(
    config: GlyphConfig,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val battery by GlyphMonitorService.telemetry.collectAsState()

    var simActive by remember { mutableStateOf(false) }
    var simDonorPct by remember { mutableIntStateOf(battery.pct.coerceIn(15, 100)) }
    var simWatts by remember { mutableFloatStateOf(5.4f) }

    DisposableEffect(Unit) {
        GlyphMonitorService.refreshSnapshot(context)
        onDispose {
            simActive = false
            GlyphEngine.releaseIfOwner(GlyphOwner.REVERSE_SHARE)
        }
    }

    fun startSim() {
        simActive = true
        val capPct = config.tuningFor(EventSlot.REVERSE_FLOOR).brightnessCapPct
        GlyphEngine.runExclusive(GlyphOwner.REVERSE_SHARE, "Reverse · ${String.format(Locale.US, "%.1fW", simWatts)}") {
            val start = SystemClock.elapsedRealtime()
            while (coroutineContext.isActive && simActive) {
                val sec = (SystemClock.elapsedRealtime() - start) / 1000f
                val frame = GlyphMath.reverseShareFrame(
                    batteryPct = simDonorPct,
                    floorPct = config.reverseFloorPct,
                    outgoingWatts = simWatts,
                    timeSec = sec,
                )
                GlyphEngine.pushLiveFrame(
                    GlyphOwner.REVERSE_SHARE,
                    frame,
                    "Reverse · ${simDonorPct}% / ${String.format(Locale.US, "%.1fW", simWatts)}",
                    eventCapPct = capPct,
                )
                delay(55L)
            }
        }
    }

    fun stopSim() {
        simActive = false
        GlyphEngine.releaseIfOwner(GlyphOwner.REVERSE_SHARE)
    }

    fun triggerCutoffTest() {
        simActive = false
        GlyphEngine.playEventSequence(
            owner = GlyphOwner.LOW_BATTERY,
            label = "Share Floor ${config.reverseFloorPct}%",
            steps = GlyphPatterns.reverseShareCutoffSequence(),
            slot = EventSlot.REVERSE_FLOOR,
            force = true,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(
            title = "Reverse Share (7.5 W)",
            subtitle = "A1–A3 tracks donor reserve; A4–A6 streams outgoing USB-C OTG wattage with safety-floor cutoff.",
            onBack = onBack,
        )

        // 1. Primary Enable & Donor Safety Floor
        SwissCard {
            SwissSwitchRow(
                title = "Auto Reverse Share monitor",
                subtitle = "Triggers automatically on reverse USB-C draw (>0.35 W).",
                checked = config.reverseShareEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(reverseShareEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Donor safety floor", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(20, 30, 40, 50),
                selected = config.reverseFloorPct,
                labelOf = { "$it%" },
                onSelect = { floor -> GlyphPrefs.update { it.copy(reverseFloorPct = floor) } },
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TelemetryMetric("Donor", "${battery.pct}%")
                TelemetryMetric("Outgoing", String.format(Locale.US, "%.1f W", battery.outgoingWatts))
                TelemetryMetric("Thermal", String.format(Locale.US, "%.1f°C", battery.tempC))
            }
        }

        // 2. Interactive 7.5 W Simulator
        SectionLabel("7.5 W Simulator")
        SwissCard {
            SwissSliderRow(
                label = "Donor Reserve",
                valueText = "$simDonorPct%",
                value = simDonorPct.toFloat(),
                valueRange = 10f..100f,
                onValueChange = { simDonorPct = it.roundToInt() },
            )
            Spacer(Modifier.height(10.dp))
            SwissSliderRow(
                label = "Outgoing Power",
                valueText = String.format(Locale.US, "%.1f W / 7.5 W", simWatts),
                value = simWatts,
                valueRange = 0f..7.5f,
                onValueChange = { simWatts = (it * 10f).roundToInt() / 10f },
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SwissButton(
                    text = if (simActive) "Stop" else "Preview",
                    icon = if (simActive) GlyphIcons.Stop else GlyphIcons.Play,
                    activeRed = simActive,
                    primaryWhite = !simActive,
                    onClick = { if (simActive) stopSim() else startSim() },
                    modifier = Modifier.weight(1f),
                )
                SwissButton(
                    text = "Test Cutoff",
                    onClick = { triggerCutoffTest() },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 3. Primary Sound Row
        SoundPickerRow(
            slot = EventSlot.REVERSE_FLOOR,
            sound = config.soundFor(EventSlot.REVERSE_FLOOR),
        )

        // 4. Collapsible Fine-Tune
        FineTuneCard(
            slot = EventSlot.REVERSE_FLOOR,
            config = config,
        )

        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun TelemetryMetric(label: String, value: String) {
    Column {
        Text(
            text = label.uppercase(),
            color = GlyphTokens.Subtle,
            style = MonoTelemetryStyle.copy(fontSize = 10.sp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = GlyphTokens.Ink,
            style = MonoTelemetryStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
        )
    }
}
