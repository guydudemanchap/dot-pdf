package app.glyph4a.data

import app.glyph4a.core.CeilingFinalePattern
import app.glyph4a.core.ChargeFillPattern
import app.glyph4a.core.LowBatteryPattern
import app.glyph4a.core.ShakePeekStyle
import app.glyph4a.core.SoundMapping

enum class AudioChannel(val label: String) {
    MEDIA("Media"),
    NOTIFICATION("Notification"),
    ALARM("Alarm"),
}

enum class HapticPunch(val label: String, val scale: Float) {
    OFF("Off", 0f),
    SUBTLE("Subtle", 0.45f),
    CRISP("Crisp", 0.78f),
    HEAVY("Heavy", 1.0f),
}

enum class ChargeScaleMode(val label: String) {
    FULL_100("0–100%"),
    CEILING_EXACT("0% → Ceiling"),
}

enum class LowCooldown(val label: String, val ms: Long) {
    ONCE("Once", -1L),
    FIVE_MIN("5m", 5 * 60_000L),
    FIFTEEN_MIN("15m", 15 * 60_000L),
}

/**
 * Context-specific semantic chimes ("Something Must Sound Like Something").
 * Synthesized purely from clean musical acoustics (fundamental + soft 2nd/3rd harmonics,
 * 8 ms cosine fade-in, natural exponential release, 48 kHz stereo normalized to 0.72).
 */
enum class BuiltInChime(val label: String, val caption: String) {
    // Charge Ceiling Finale ("Ascending / Resolved")
    WARM_RESOLVE("Warm Resolve", "Staggered Cmaj9 chord"),
    ASCENDING_FIFTH("Ascending Fifth", "C5 → G5 lift"),
    RISING_TRIAD("Rising Triad", "F4 → A4 → C5"),
    CRISP_DONE("Crisp Done", "880 → 1175 Hz double-tap"),

    // Low Battery ("Low / Draining / Descending")
    POWER_DOWN("Power Down", "E4 → C4 → A3 descent"),
    LOW_DESK_TAP("Low Desk Tap", "Two 220 Hz pulses → 147 Hz knock"),
    DRAINING_SIGH("Draining Sigh", "B3 → A3 downward glide"),
    MUTED_WARNING("Muted Warning", "D4 → B3 minor third"),

    // Reverse Share Floor
    FLOOR_DROP("Floor Drop", "G4 → D4 drop"),

    // Utility / Shake Peek / Metronome
    SOFT_WOOD_TAP("Soft Wood Tap", "18 ms warm 520 Hz tap"),
    GLASS_PIN("Glass Pin", "28 ms 1175 Hz pin"),

    // Universal Silent
    SILENT("Silent", "Visual & haptic only"),
}

enum class SoundSourceType {
    BUILT_IN,
    IMPORTED_FILE,
    SYSTEM_RINGTONE,
}

enum class SoundMaxDuration(val label: String, val ms: Long) {
    SEC_1("1.0s", 1000L),
    SEC_2_5("2.5s", 2500L),
    SEC_4("4.0s", 4000L),
    SEC_6("6.0s", 6000L),
    FULL("Full", 0L),
}

enum class EventSlot(val label: String, val curatedChimes: List<BuiltInChime>) {
    CEILING_FINALE(
        "Charge Ceiling Finale",
        listOf(
            BuiltInChime.WARM_RESOLVE,
            BuiltInChime.ASCENDING_FIFTH,
            BuiltInChime.RISING_TRIAD,
            BuiltInChime.CRISP_DONE,
            BuiltInChime.SILENT,
        ),
    ),
    LOW_BATTERY(
        "Low Battery",
        listOf(
            BuiltInChime.POWER_DOWN,
            BuiltInChime.LOW_DESK_TAP,
            BuiltInChime.DRAINING_SIGH,
            BuiltInChime.MUTED_WARNING,
            BuiltInChime.SILENT,
        ),
    ),
    REVERSE_FLOOR(
        "Reverse Share Floor",
        listOf(
            BuiltInChime.FLOOR_DROP,
            BuiltInChime.POWER_DOWN,
            BuiltInChime.SILENT,
        ),
    ),
    SHAKE_PEEK(
        "Shake Peek",
        listOf(
            BuiltInChime.SOFT_WOOD_TAP,
            BuiltInChime.GLASS_PIN,
            BuiltInChime.SILENT,
        ),
    ),
    FOCUS_COMPLETE(
        "Focus Complete",
        listOf(
            BuiltInChime.WARM_RESOLVE,
            BuiltInChime.ASCENDING_FIFTH,
            BuiltInChime.SOFT_WOOD_TAP,
            BuiltInChime.SILENT,
        ),
    ),
    PROGRESS_COMPLETE(
        "Progress Complete",
        listOf(
            BuiltInChime.WARM_RESOLVE,
            BuiltInChime.ASCENDING_FIFTH,
            BuiltInChime.SOFT_WOOD_TAP,
            BuiltInChime.SILENT,
        ),
    ),
    METRONOME(
        "Metronome",
        listOf(
            BuiltInChime.SOFT_WOOD_TAP,
            BuiltInChime.GLASS_PIN,
            BuiltInChime.SILENT,
        ),
    ),
    COMPOSER(
        "Composer",
        listOf(
            BuiltInChime.WARM_RESOLVE,
            BuiltInChime.ASCENDING_FIFTH,
            BuiltInChime.SOFT_WOOD_TAP,
            BuiltInChime.SILENT,
        ),
    ),
}

data class SoundSlotConfig(
    val sourceType: SoundSourceType = SoundSourceType.BUILT_IN,
    val chime: BuiltInChime = BuiltInChime.WARM_RESOLVE,
    val customUri: String? = null,
    val customTitle: String? = null,
    val trimStartMs: Long = 0L,
    val maxDuration: SoundMaxDuration = SoundMaxDuration.SEC_4,
    val gainPct: Int = 100,
    val syncGlyphToAudio: Boolean = false,
) {
    val displayTitle: String
        get() = when (sourceType) {
            SoundSourceType.BUILT_IN -> chime.label
            SoundSourceType.IMPORTED_FILE -> customTitle?.takeIf { it.isNotBlank() } ?: "Imported Audio"
            SoundSourceType.SYSTEM_RINGTONE -> customTitle?.takeIf { it.isNotBlank() } ?: "System Chime"
        }

    val isSilent: Boolean
        get() = sourceType == SoundSourceType.BUILT_IN && chime == BuiltInChime.SILENT
}

data class EventTuning(
    val customPatternSlot: Int? = null,
    val speed: Float = 1.0f,
    val brightnessCapPct: Int = 100,
    val hapticPunch: HapticPunch = HapticPunch.CRISP,
    val repeatCount: Int = 1,
)

data class ComposerSlot(
    val index: Int,
    val name: String,
    val bpm: Int = 140,
    val steps: List<IntArray> = List(16) { IntArray(6) },
) {
    fun hasAnyLit(): Boolean = steps.any { col -> col.any { it > 0 } }
}

fun defaultSoundSlots(): Map<EventSlot, SoundSlotConfig> = mapOf(
    EventSlot.CEILING_FINALE to SoundSlotConfig(chime = BuiltInChime.WARM_RESOLVE),
    EventSlot.LOW_BATTERY to SoundSlotConfig(chime = BuiltInChime.LOW_DESK_TAP),
    EventSlot.REVERSE_FLOOR to SoundSlotConfig(chime = BuiltInChime.FLOOR_DROP),
    EventSlot.SHAKE_PEEK to SoundSlotConfig(chime = BuiltInChime.SILENT),
    EventSlot.FOCUS_COMPLETE to SoundSlotConfig(chime = BuiltInChime.WARM_RESOLVE),
    EventSlot.PROGRESS_COMPLETE to SoundSlotConfig(chime = BuiltInChime.ASCENDING_FIFTH),
    EventSlot.METRONOME to SoundSlotConfig(chime = BuiltInChime.SOFT_WOOD_TAP),
    EventSlot.COMPOSER to SoundSlotConfig(chime = BuiltInChime.SOFT_WOOD_TAP),
)

fun defaultEventTuning(): Map<EventSlot, EventTuning> = mapOf(
    EventSlot.CEILING_FINALE to EventTuning(hapticPunch = HapticPunch.HEAVY),
    EventSlot.LOW_BATTERY to EventTuning(hapticPunch = HapticPunch.HEAVY),
    EventSlot.REVERSE_FLOOR to EventTuning(hapticPunch = HapticPunch.HEAVY),
    EventSlot.SHAKE_PEEK to EventTuning(hapticPunch = HapticPunch.CRISP),
    EventSlot.FOCUS_COMPLETE to EventTuning(hapticPunch = HapticPunch.SUBTLE),
    EventSlot.PROGRESS_COMPLETE to EventTuning(hapticPunch = HapticPunch.CRISP),
    EventSlot.METRONOME to EventTuning(hapticPunch = HapticPunch.CRISP),
    EventSlot.COMPOSER to EventTuning(hapticPunch = HapticPunch.SUBTLE),
)

fun defaultComposerSlots(): List<ComposerSlot> = List(6) { idx ->
    ComposerSlot(
        index = idx,
        name = "Slot ${idx + 1}",
        bpm = 140,
        steps = List(16) { IntArray(6) },
    )
}

data class GlyphConfig(
    val sfxMuted: Boolean = false,
    // Global Studio / Hardware Settings
    val audioChannel: AudioChannel = AudioChannel.MEDIA,
    val globalHapticPunch: HapticPunch = HapticPunch.CRISP,
    val masterBrightnessCapPct: Int = 100,
    val nightDimEnabled: Boolean = false,
    val nightDimStartHour: Int = 22,
    val nightDimEndHour: Int = 7,
    val nightDimMaxHwLight: Int = 900,
    val lowBatteryCooldown: LowCooldown = LowCooldown.ONCE,
    val respectDnd: Boolean = false,
    // 1. Charge & Ceiling Finale
    val chargeEnabled: Boolean = false,
    val chargeCeilingPct: Int = 85,
    val chargeScaleMode: ChargeScaleMode = ChargeScaleMode.FULL_100,
    val chargeFillPattern: ChargeFillPattern = ChargeFillPattern.LIQUID_SURGE,
    val ceilingFinalePattern: CeilingFinalePattern = CeilingFinalePattern.ONE_TWO_THREE_FULL,
    // 2. Low Battery
    val lowBatteryEnabled: Boolean = false,
    val lowBatteryThresholdPct: Int = 15,
    val lowBatteryPattern: LowBatteryPattern = LowBatteryPattern.ONE_TWO_TAP,
    // 3. Reverse Share (7.5 W Autonomous Tool)
    val reverseShareEnabled: Boolean = false,
    val reverseFloorPct: Int = 30,
    // 4. Volume & Live Progress
    val volumeMirrorEnabled: Boolean = false,
    val volumeMechanicalTick: Boolean = false,
    val progressMirrorEnabled: Boolean = false,
    // 5. Shake Peek
    val shakePeekEnabled: Boolean = false,
    val shakePeekStyle: ShakePeekStyle = ShakePeekStyle.LINEAR_30,
    val shakeHoldMs: Long = 2500L,
    val shakeSensitivity: Float = 0.55f,
    // 6. Sound & Room
    val soundMapping: SoundMapping = SoundMapping.BOTTOM_UP_PEAK,
    val soundSensitivity: Float = 0.65f,
    // 7. Metronome & Decibel Guard
    val metronomeBpm: Int = 100,
    val metronomeBeats: Int = 4,
    val metronomeClick: Boolean = true,
    val dbGuardThreshold: Int = 72,
    // 8. Arcade high scores
    val stopLightBest: Int = 0,
    val echoBest: Int = 0,
    // 9. Universal per-slot Sound Configs, Event Tunings, and 6 Saved Composer Slots
    val soundSlots: Map<EventSlot, SoundSlotConfig> = defaultSoundSlots(),
    val eventTuning: Map<EventSlot, EventTuning> = defaultEventTuning(),
    val composerSlots: List<ComposerSlot> = defaultComposerSlots(),
) {
    val needsBackgroundMonitor: Boolean
        get() = chargeEnabled || lowBatteryEnabled || reverseShareEnabled || volumeMirrorEnabled || shakePeekEnabled

    fun soundFor(slot: EventSlot): SoundSlotConfig =
        soundSlots[slot] ?: defaultSoundSlots().getValue(slot)

    fun tuningFor(slot: EventSlot): EventTuning =
        eventTuning[slot] ?: defaultEventTuning().getValue(slot)

    fun savedCustomSlotFor(slot: EventSlot): ComposerSlot? {
        val idx = tuningFor(slot).customPatternSlot ?: return null
        return composerSlots.getOrNull(idx)?.takeIf { it.hasAnyLit() }
    }
}
