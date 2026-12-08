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
import app.glyph4a.core.FinaleSound
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphPatterns
import app.glyph4a.core.LowBatteryPattern
import app.glyph4a.core.LowBatterySound
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.service.GlyphMonitorService
import app.glyph4a.ui.ChoiceChipsRow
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
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val battery by GlyphMonitorService.telemetry.collectAsState()

    DisposableEffect(Unit) {
        GlyphMonitorService.refreshSnapshot(context)
        onDispose { GlyphEngine.releaseIfOwner(GlyphOwner.PREVIEW) }
    }

    fun previewFill(pattern: ChargeFillPattern) {
        // Passive charging climb preview is 100% SILENT and stops automatically after one clean sweep.
        GlyphEngine.runExclusive(GlyphOwner.PREVIEW, "Preview · ${pattern.label}") {
            val start = SystemClock.elapsedRealtime()
            val durationMs = 2400L
            while (coroutineContext.isActive) {
                val elapsed = SystemClock.elapsedRealtime() - start
                if (elapsed >= durationMs) break
                val t = elapsed / 1000f
                val pct = 18f + (elapsed.toFloat() / durationMs) * (config.chargeCeilingPct - 18f)
                val frame = GlyphPatterns.chargeFillFrame(pattern, pct, watts = 32f, tempC = 34f, timeSec = t)
                GlyphEngine.pushLiveFrame(GlyphOwner.PREVIEW, frame, "Preview · ${pattern.label}")
                delay(60L)
            }
        }
    }

    fun triggerFinale(pattern: CeilingFinalePattern, sound: FinaleSound) {
        val seq = GlyphPatterns.ceilingFinaleSequence(pattern)
        GlyphEngine.playSequence(
            owner = GlyphOwner.CEILING_FINALE,
            label = "Finale · ${pattern.label}",
            steps = seq,
            finaleSound = sound,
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
            subtitle = "Silent charging climb on A1–A6 with a one-shot celebration when Phone (4a) hits your ceiling.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            subtitle = "Battery ${battery.pct}% · Ceiling ${config.chargeCeilingPct}%",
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
            Text(
                text = "Charge ceiling",
                color = GlyphTokens.Muted,
                fontFamily = GeistSans,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(80, 85, 90, 95, 100),
                selected = config.chargeCeilingPct,
                labelOf = { "$it%" },
                onSelect = { pct -> GlyphPrefs.update { it.copy(chargeCeilingPct = pct) } },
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
                    triggerFinale(pattern, config.finaleSound)
                },
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Finale sound",
                color = GlyphTokens.Muted,
                fontFamily = GeistSans,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = FinaleSound.entries,
                selected = config.finaleSound,
                labelOf = { it.label },
                onSelect = { sound -> GlyphPrefs.update { it.copy(finaleSound = sound) } },
            )
            Spacer(Modifier.height(16.dp))
            SwissButton(
                text = "Test Ceiling Finale Now",
                icon = GlyphIcons.Play,
                primaryWhite = true,
                onClick = { triggerFinale(config.ceilingFinalePattern, config.finaleSound) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 2. Low Battery

@Composable
fun LowBatterySheet(
    config: GlyphConfig,
    levels: IntArray,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val battery by GlyphMonitorService.telemetry.collectAsState()

    DisposableEffect(Unit) {
        GlyphMonitorService.refreshSnapshot(context)
        onDispose { GlyphEngine.releaseIfOwner(GlyphOwner.LOW_BATTERY) }
    }

    fun previewLow(pattern: LowBatteryPattern, sound: LowBatterySound) {
        GlyphEngine.playSequence(
            owner = GlyphOwner.LOW_BATTERY,
            label = "Low · ${pattern.label}",
            steps = GlyphPatterns.lowBatterySequence(pattern),
            lowSound = sound,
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
            subtitle = "Crisp single-cycle bottom-zone warning anchored on A5–A6 when unplugged.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            subtitle = "Current ${battery.pct}% · Alert ≤ ${config.lowBatteryThresholdPct}%",
        )

        SwissCard {
            SwissSwitchRow(
                title = "Low Battery expression",
                subtitle = "Plays once when battery drops to threshold; resets after recharging +3%.",
                checked = config.lowBatteryEnabled,
                onCheckedChange = { enabled ->
                    GlyphPrefs.update { it.copy(lowBatteryEnabled = enabled) }
                    GlyphMonitorService.sync(context)
                },
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Alert threshold",
                color = GlyphTokens.Muted,
                fontFamily = GeistSans,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(20, 15, 10),
                selected = config.lowBatteryThresholdPct,
                labelOf = { "$it%" },
                onSelect = { pct -> GlyphPrefs.update { it.copy(lowBatteryThresholdPct = pct) } },
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Alert sound",
                color = GlyphTokens.Muted,
                fontFamily = GeistSans,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = LowBatterySound.entries,
                selected = config.lowBatterySound,
                labelOf = { it.label },
                onSelect = { sound -> GlyphPrefs.update { it.copy(lowBatterySound = sound) } },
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
                    previewLow(pattern, config.lowBatterySound)
                },
            )
            Spacer(Modifier.height(16.dp))
            SwissButton(
                text = "Preview Low Battery",
                icon = GlyphIcons.Play,
                primaryWhite = true,
                onClick = { previewLow(config.lowBatteryPattern, config.lowBatterySound) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 3. Autonomous Tool: Reverse Share (7.5 W)

@Composable
fun ReverseShareSheet(
    config: GlyphConfig,
    levels: IntArray,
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
                )
                delay(65L)
            }
        }
    }

    fun stopSim() {
        simActive = false
        GlyphEngine.releaseIfOwner(GlyphOwner.REVERSE_SHARE)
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
            Text(
                text = "Donor safety floor",
                color = GlyphTokens.Muted,
                fontFamily = GeistSans,
                fontSize = 12.sp,
            )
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SwissButton(
                    text = if (simActive) "Stop Preview" else "Live Preview",
                    icon = if (simActive) GlyphIcons.Stop else GlyphIcons.Play,
                    activeRed = simActive,
                    primaryWhite = !simActive,
                    onClick = { if (simActive) stopSim() else startSim() },
                    modifier = Modifier.weight(1f),
                )
                SwissButton(
                    text = "Test Cutoff",
                    onClick = {
                        simActive = false
                        GlyphEngine.playSequence(
                            owner = GlyphOwner.LOW_BATTERY,
                            label = "Share Floor ${config.reverseFloorPct}%",
                            steps = GlyphPatterns.reverseShareCutoffSequence(),
                            lowSound = config.lowBatterySound,
                            force = true,
                        )
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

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
