package app.glyph4a.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.data.ComposerSlot
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.HapticPunch
import kotlin.math.roundToInt

/**
 * Reusable Apple HIG Per-Event Tuning Card inside drill-down sheets:
 * Custom Composer Slot selector (optional), Universal Sound Picker, Speed, Brightness Cap,
 * Haptic Punch, Repeat Count, and 1-tap Live Test.
 */
@Composable
fun EventTuningCard(
    slot: EventSlot,
    config: GlyphConfig,
    allowCustomComposerPattern: Boolean = false,
    showSpeedAndRepeat: Boolean = true,
    liveTestLabel: String = "Live Test",
    onLiveTest: (() -> Unit)? = null,
) {
    val sound = config.soundFor(slot)
    val tuning = config.tuningFor(slot)
    val savedNonEmpty: List<ComposerSlot> = config.composerSlots.filter { it.hasAnyLit() }

    SwissCard {
        SoundPickerRow(slot = slot, sound = sound)

        if (allowCustomComposerPattern) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Pattern source (Built-in or Saved Composer Slot)",
                color = GlyphTokens.Muted,
                fontFamily = GeistSans,
                fontSize = 12.sp,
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
                onSelect = { idx ->
                    GlyphPrefs.updateTuning(slot) { it.copy(customPatternSlot = idx) }
                },
            )
        }

        if (showSpeedAndRepeat) {
            Spacer(Modifier.height(14.dp))
            Text(text = "Animation speed", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(0.5f, 0.75f, 1.0f, 1.5f, 2.0f),
                selected = tuning.speed,
                labelOf = { "${it}×" },
                onSelect = { sp -> GlyphPrefs.updateTuning(slot) { it.copy(speed = sp) } },
            )
        }

        Spacer(Modifier.height(14.dp))
        SwissSliderRow(
            label = "Brightness cap",
            valueText = "${tuning.brightnessCapPct}%",
            value = tuning.brightnessCapPct.toFloat(),
            valueRange = 15f..100f,
            onValueChange = { v -> GlyphPrefs.updateTuning(slot) { it.copy(brightnessCapPct = v.roundToInt()) } },
        )

        Spacer(Modifier.height(10.dp))
        Text(text = "Haptic punch", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        ChoiceChipsRow(
            items = HapticPunch.entries,
            selected = tuning.hapticPunch,
            labelOf = { it.label },
            onSelect = { p -> GlyphPrefs.updateTuning(slot) { it.copy(hapticPunch = p) } },
        )

        if (showSpeedAndRepeat) {
            Spacer(Modifier.height(14.dp))
            Text(text = "Repeat count", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            ChoiceChipsRow(
                items = listOf(1, 2, 3),
                selected = tuning.repeatCount,
                labelOf = { "${it}×" },
                onSelect = { r -> GlyphPrefs.updateTuning(slot) { it.copy(repeatCount = r) } },
            )
        }

        if (onLiveTest != null) {
            Spacer(Modifier.height(16.dp))
            SwissButton(
                text = liveTestLabel,
                icon = GlyphIcons.Play,
                primaryWhite = true,
                onClick = onLiveTest,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
