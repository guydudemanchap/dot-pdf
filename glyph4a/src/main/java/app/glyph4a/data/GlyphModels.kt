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

enum class SoundGroup(val label: String) {
    TACTILE("Tactile"),
    HARMONIC("Harmonic"),
    DEEP("Deep"),
    MINIMAL("Minimal"),
}

/** 16 sculpted 48 kHz stereo PCM DSP chimes organized into 4 Swiss-curated groups. */
enum class BuiltInChime(val label: String, val group: SoundGroup) {
    // Tactile
    DESK_KNOCK("Desk Knock", SoundGroup.TACTILE),
    BRAUN_RELAY("Braun Relay", SoundGroup.TACTILE),
    CARBON_TICK("Carbon Tick", SoundGroup.TACTILE),
    POCKET_OPERATOR("Pocket Operator", SoundGroup.TACTILE),

    // Harmonic
    NOTHING_GLASS("Nothing Glass", SoundGroup.HARMONIC),
    CRYSTAL_BLOOM("Crystal Bloom", SoundGroup.HARMONIC),
    ANALOG_RHODES("Analog Rhodes", SoundGroup.HARMONIC),
    BELL_SHIMMER("Bell Shimmer", SoundGroup.HARMONIC),

    // Deep
    SUB_THUD_RESOLVE("Sub Thud + Resolve", SoundGroup.DEEP),
    PULSE_808("808 Pulse", SoundGroup.DEEP),
    SONAR_DEEP("Sonar Deep", SoundGroup.DEEP),
    LOW_EMBER("Low Ember", SoundGroup.DEEP),

    // Minimal
    TEENAGE_PERC("Teenage Perc", SoundGroup.MINIMAL),
    SOFT_MARIMBA("Soft Marimba", SoundGroup.MINIMAL),
    WARM_PING("Warm Ping", SoundGroup.MINIMAL),
    SILENT("Silent", SoundGroup.MINIMAL),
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

enum class EventSlot(val label: String) {
    CEILING_FINALE("Charge Ceiling Finale"),
    LOW_BATTERY("Low Battery"),
    SHAKE_PEEK("Shake Peek"),
    FOCUS_COMPLETE("Focus Complete"),
    REVERSE_FLOOR("Reverse Share Floor"),
    PROGRESS_COMPLETE("Progress Complete"),
    METRONOME("Metronome"),
    COMPOSER("Composer"),
}

data class SoundSlotConfig(
    val sourceType: SoundSourceType = SoundSourceType.BUILT_IN,
    val chime: BuiltInChime = BuiltInChime.CRYSTAL_BLOOM,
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
    val customPatternSlot: Int? = null, // 0..5 index into composerSlots; null = built-in
    val speed: Float = 1.0f,            // 0.5, 0.75, 1.0, 1.5, 2.0
    val brightnessCapPct: Int = 100,    // 15..100
    val hapticPunch: HapticPunch = HapticPunch.CRISP,
    val repeatCount: Int = 1,           // 1, 2, 3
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
    EventSlot.CEILING_FINALE to SoundSlotConfig(chime = BuiltInChime.CRYSTAL_BLOOM),
    EventSlot.LOW_BATTERY to SoundSlotConfig(chime = BuiltInChime.DESK_KNOCK),
    EventSlot.SHAKE_PEEK to SoundSlotConfig(chime = BuiltInChime.SILENT),
    EventSlot.FOCUS_COMPLETE to SoundSlotConfig(chime = BuiltInChime.NOTHING_GLASS),
    EventSlot.REVERSE_FLOOR to SoundSlotConfig(chime = BuiltInChime.SUB_THUD_RESOLVE),
    EventSlot.PROGRESS_COMPLETE to SoundSlotConfig(chime = BuiltInChime.BELL_SHIMMER),
    EventSlot.METRONOME to SoundSlotConfig(chime = BuiltInChime.BRAUN_RELAY),
    EventSlot.COMPOSER to SoundSlotConfig(chime = BuiltInChime.SOFT_MARIMBA),
)

fun defaultEventTuning(): Map<EventSlot, EventTuning> = mapOf(
    EventSlot.CEILING_FINALE to EventTuning(hapticPunch = HapticPunch.HEAVY),
    EventSlot.LOW_BATTERY to EventTuning(hapticPunch = HapticPunch.HEAVY),
    EventSlot.SHAKE_PEEK to EventTuning(hapticPunch = HapticPunch.CRISP),
    EventSlot.FOCUS_COMPLETE to EventTuning(hapticPunch = HapticPunch.SUBTLE),
    EventSlot.REVERSE_FLOOR to EventTuning(hapticPunch = HapticPunch.HEAVY),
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
    val chargeFillPattern: ChargeFillPattern = ChargeFillPattern.LINEAR_30,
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
