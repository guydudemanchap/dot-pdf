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
import app.glyph4a.data.ChargeScaleMode
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.service.GlyphMonitorService
import app.glyph4a.ui.ChoiceChipsRow
import app.glyph4a.ui.EventTuningCard
import app.glyph4a.ui.GeistSans
import app.glyph4a.ui.GlyphIcons
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.HardwareTwinHero
import app.glyph4a.ui.MonoTelemetryStyle
import app.glyph4a.ui.PatternRadioList
import app.glyph4a.ui.SectionLabel
import app.glyph4a.ui.SheetHeader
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
    levels: IntArray,
    hwLevels: IntArray,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val battery by GlyphMonitorService.telemetry.collectAsState()

    DisposableEffect(Unit) {
        GlyphMonitorService.refreshSnapshot(context)
        onDispose { GlyphEngine.releaseIfOwner(GlyphOwner.PREVIEW) }
    }

    fun previewFill(pattern: ChargeFillPattern) {
        // Passive charging climb preview is 100% SILENT and stops automatically after one sweep.
        val capPct = config.tuningFor(EventSlot.CEILING_FINALE).brightnessCapPct
        GlyphEngine.runExclusive(GlyphOwner.PREVIEW, "Preview · ${pattern.label}") {
            val start = SystemClock.elapsedRealtime()
            val durationMs = 2400L
            while (coroutineContext.isActive) {
                val elapsed = SystemClock.elapsedRealtime() - start
                if (elapsed >= durationMs) break
                val t = elapsed / 1000f
                val pct = 12f + (elapsed.toFloat() / durationMs) * (config.chargeCeilingPct - 12f)
                val frame = GlyphPatterns.chargeFillFrame(
                    pattern = pattern,
                    batteryPct = pct,
                    watts = 32f,
                    tempC = 34f,
                    timeSec = t,
                    ceilingPct = config.chargeCeilingPct,
                    scaleMode = config.chargeScaleMode,
                )
                GlyphEngine.pushLiveFrame(GlyphOwner.PREVIEW, frame, "Preview · ${pattern.label}", eventCapPct = capPct)
                delay(55L)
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Charge & Ceiling Finale",
            subtitle = "Silent charging climb on A1–A6 with tri-sensory 12-bit bloom when Phone (4a) hits your ceiling.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = "Battery ${battery.pct}% · Ceiling ${config.chargeCeilingPct}% · ${config.chargeScaleMode.label}",
        )

        SwissCard {
            SwissSwitchRow(
                title = "Charge & Ceiling monitor",
                subtitle = "Runs silently while plugged in; fires ceiling finale once and goes idle.",
                checked = config.chargeEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(chargeEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Charge ceiling", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(80, 85, 90, 95, 100),
                selected = config.chargeCeilingPct,
                labelOf = { "$it%" },
                onSelect = { pct -> GlyphPrefs.update { it.copy(chargeCeilingPct = pct) } },
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (config.chargeScaleMode == ChargeScaleMode.CEILING_EXACT) {
                    "Scale: 0% → ${config.chargeCeilingPct}% (${String.format(Locale.US, "%.1f%%/bar", config.chargeCeilingPct / 6f)})"
                } else {
                    "Scale: 0–100% clamped (1% lights A6=L1; only 100% locks A1=L5)"
                },
                color = GlyphTokens.Muted,
                fontFamily = GeistSans,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = ChargeScaleMode.entries,
                selected = config.chargeScaleMode,
                labelOf = { it.label },
                onSelect = { m -> GlyphPrefs.update { it.copy(chargeScaleMode = m) } },
            )
        }

        SectionLabel("10 Charge Fill Patterns (Silent)")
        SwissCard {
            PatternRadioList(
                items = ChargeFillPattern.entries,
                selected = config.chargeFillPattern,
                labelOf = { it.label },
                onSelectAndPreview = { pattern ->
                    GlyphPrefs.update { it.copy(chargeFillPattern = pattern) }
                    previewFill(pattern)
                },
            )
        }

        SectionLabel("Ceiling Finale · 9 Patterns")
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
        }

        SectionLabel("Finale Sound, Speed & Haptics")
        EventTuningCard(
            slot = EventSlot.CEILING_FINALE,
            config = config,
            allowCustomComposerPattern = true,
            liveTestLabel = "Test Ceiling Finale Now",
            onLiveTest = { triggerFinale() },
        )

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 2. Low Battery

@Composable
fun LowBatterySheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Low Battery",
            subtitle = "Crisp bottom-zone warning anchored on A5–A6 with X-axis desk-knock haptics and studio sound.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = "Current ${battery.pct}% · Alert ≤ ${config.lowBatteryThresholdPct}% · ${config.lowBatteryCooldown.label}",
        )

        SwissCard {
            SwissSwitchRow(
                title = "Low Battery expression",
                subtitle = "Triggers below threshold; repeat interval configurable in Settings.",
                checked = config.lowBatteryEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(lowBatteryEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Alert threshold", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(20, 15, 10),
                selected = config.lowBatteryThresholdPct,
                labelOf = { "$it%" },
                onSelect = { pct -> GlyphPrefs.update { it.copy(lowBatteryThresholdPct = pct) } },
            )
        }

        SectionLabel("9 Expression Patterns")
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
        }

        SectionLabel("Alert Sound, Speed & Haptics")
        EventTuningCard(
            slot = EventSlot.LOW_BATTERY,
            config = config,
            allowCustomComposerPattern = true,
            liveTestLabel = "Preview Low Battery",
            onLiveTest = { previewLow() },
        )

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 3. Autonomous Tool: Reverse Share (7.5 W)

@Composable
fun ReverseShareSheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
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
        GlyphEngine.runExclusive(GlyphOwner.REVERSE_SHARE, "Reverse Sim · ${String.format(Locale.US, "%.1fW", simWatts)}") {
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
                delay(65L)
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Reverse Share (7.5 W)",
            subtitle = "Eyes-free USB-C OTG power-share telemetry for Phone (4a)’s 5,400 mAh battery. A1–A3 tracks donor reserve; A4–A6 streams live outgoing wattage downward toward USB-C.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = "A1–A3 Reserve · A4–A6 ${String.format(Locale.US, "%.1f W", if (simActive) simWatts else battery.outgoingWatts)} out",
        )

        SwissCard {
            SwissSwitchRow(
                title = "Auto Reverse Share monitor",
                subtitle = "Activates automatically on reverse USB-C draw (>0.35 W) and fires cutoff cue at your safety floor.",
                checked = config.reverseShareEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(reverseShareEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(text = "Donor safety floor", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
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

        SectionLabel("7.5 W USB-C Interactive Simulator")
        SwissCard {
            SwissSliderRow(
                label = "Simulated Donor Reserve",
                valueText = "$simDonorPct%",
                value = simDonorPct.toFloat(),
                valueRange = 10f..100f,
                onValueChange = { simDonorPct = it.roundToInt() },
            )
            Spacer(Modifier.height(8.dp))
            SwissSliderRow(
                label = "Outgoing OTG Power",
                valueText = String.format(Locale.US, "%.1f W / 7.5 W", simWatts),
                value = simWatts,
                valueRange = 0f..7.5f,
                onValueChange = { simWatts = (it * 10f).roundToInt() / 10f },
            )
            Spacer(Modifier.height(14.dp))
            SwissButton(
                text = if (simActive) "Stop Preview" else "Live 7.5 W Preview",
                icon = if (simActive) GlyphIcons.Stop else GlyphIcons.Play,
                activeRed = simActive,
                primaryWhite = !simActive,
                onClick = { if (simActive) stopSim() else startSim() },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionLabel("Safety Floor Cutoff Sound & Tuning")
        EventTuningCard(
            slot = EventSlot.REVERSE_FLOOR,
            config = config,
            liveTestLabel = "Test Floor Cutoff",
            onLiveTest = { triggerCutoffTest() },
        )

        Spacer(Modifier.height(24.dp))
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
