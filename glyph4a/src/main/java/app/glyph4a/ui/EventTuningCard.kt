package app.glyph4a.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.data.ChargeScaleMode
import app.glyph4a.data.ComposerSlot
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.HapticPunch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Apple HIG Progressive Disclosure collapsible `Fine-Tune ▾` card (collapsed by default).
 * Holds secondary knobs (Scale Mode, Custom Composer Pattern, Speed, Brightness Cap,
 * Haptic Punch, Repeat Count) so primary sheet views stay calm and scannable.
 */
@Composable
fun FineTuneCard(
    slot: EventSlot,
    config: GlyphConfig,
    allowCustomComposerPattern: Boolean = false,
    showChargeScaleMode: Boolean = false,
    showSpeedAndRepeat: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val tuning = config.tuningFor(slot)
    val savedNonEmpty: List<ComposerSlot> = config.composerSlots.filter { it.hasAnyLit() }

    val summary = buildString {
        if (showSpeedAndRepeat) append("${tuning.speed}× · ")
        append("${tuning.brightnessCapPct}% · ${tuning.hapticPunch.label}")
        if (showSpeedAndRepeat && tuning.repeatCount > 1) append(" · ${tuning.repeatCount}×")
    }

    SwissCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 32.dp)
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Fine-Tune",
                    color = GlyphTokens.Ink,
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                )
                Text(
                    text = summary,
                    color = GlyphTokens.Subtle,
                    style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                )
            }
            Text(
                text = if (expanded) "▴" else "▾",
                color = GlyphTokens.Muted,
                fontSize = 16.sp,
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column {
                Spacer(Modifier.height(16.dp))

                if (showChargeScaleMode) {
                    Text(
                        text = if (config.chargeScaleMode == ChargeScaleMode.CEILING_EXACT) {
                            "Scale: 0% → ${config.chargeCeilingPct}% (${String.format(Locale.US, "%.1f%%/bar", config.chargeCeilingPct / 6f)})"
                        } else {
                            "Scale: 0–100% clamped (1% → A6=L1; 100% → A1=L5)"
                        },
                        color = GlyphTokens.Muted,
                        fontFamily = GeistSans,
                        fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    ChoiceChipsRow(
                        items = ChargeScaleMode.entries,
                        selected = config.chargeScaleMode,
                        labelOf = { it.label },
                        onSelect = { m -> GlyphPrefs.update { it.copy(chargeScaleMode = m) } },
                    )
                    Spacer(Modifier.height(14.dp))
                }

                if (allowCustomComposerPattern && savedNonEmpty.isNotEmpty()) {
                    Text(
                        text = "Pattern source",
                        color = GlyphTokens.Muted,
                        fontFamily = GeistSans,
                        fontSize = 12.5.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    val choices: List<Int?> = listOf(null) + savedNonEmpty.map { it.index }
                    ChoiceChipsRow(
                        items = choices,
                        selected = if (tuning.customPatternSlot != null && savedNonEmpty.any { it.index == tuning.customPatternSlot }) {
                            tuning.customPatternSlot
                        } else {
                            null
                        },
                        labelOf = { idx ->
                            if (idx == null) "Built-in"
                            else "Custom: ${config.composerSlots.getOrNull(idx)?.name ?: "Slot ${idx + 1}"}"
                        },
                        onSelect = { idx -> GlyphPrefs.updateTuning(slot) { it.copy(customPatternSlot = idx) } },
                    )
                    Spacer(Modifier.height(14.dp))
                }

                if (showSpeedAndRepeat) {
                    Text(text = "Speed", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
                    Spacer(Modifier.height(8.dp))
                    ChoiceChipsRow(
                        items = listOf(0.5f, 0.75f, 1.0f, 1.5f, 2.0f),
                        selected = tuning.speed,
                        labelOf = { "${it}×" },
                        onSelect = { sp -> GlyphPrefs.updateTuning(slot) { it.copy(speed = sp) } },
                    )
                    Spacer(Modifier.height(14.dp))
                }

                SwissSliderRow(
                    label = "Brightness cap",
                    valueText = "${tuning.brightnessCapPct}%",
                    value = tuning.brightnessCapPct.toFloat(),
                    valueRange = 15f..100f,
                    onValueChange = { v -> GlyphPrefs.updateTuning(slot) { it.copy(brightnessCapPct = v.roundToInt()) } },
                )

                Spacer(Modifier.height(12.dp))
                Text(text = "Haptic punch", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
                Spacer(Modifier.height(8.dp))
                ChoiceChipsRow(
                    items = HapticPunch.entries,
                    selected = tuning.hapticPunch,
                    labelOf = { it.label },
                    onSelect = { p -> GlyphPrefs.updateTuning(slot) { it.copy(hapticPunch = p) } },
                )

                if (showSpeedAndRepeat) {
                    Spacer(Modifier.height(14.dp))
                    Text(text = "Repeat", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
                    Spacer(Modifier.height(8.dp))
                    ChoiceChipsRow(
                        items = listOf(1, 2, 3),
                        selected = tuning.repeatCount,
                        labelOf = { "${it}×" },
                        onSelect = { r -> GlyphPrefs.updateTuning(slot) { it.copy(repeatCount = r) } },
                    )
                }
            }
        }
    }
}
