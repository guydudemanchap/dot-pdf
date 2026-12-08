package app.glyph4a.data

import android.content.Context
import android.content.SharedPreferences
import app.glyph4a.core.CeilingFinalePattern
import app.glyph4a.core.ChargeFillPattern
import app.glyph4a.core.FinaleSound
import app.glyph4a.core.LowBatteryPattern
import app.glyph4a.core.LowBatterySound
import app.glyph4a.core.ShakePeekStyle
import app.glyph4a.core.SoundMapping
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class GlyphConfig(
    val sfxMuted: Boolean = false,
    // 1. Charge & Ceiling Finale
    val chargeEnabled: Boolean = false,
    val chargeCeilingPct: Int = 85,
    val chargeFillPattern: ChargeFillPattern = ChargeFillPattern.LINEAR_30,
    val ceilingFinalePattern: CeilingFinalePattern = CeilingFinalePattern.ONE_TWO_THREE_FULL,
    val finaleSound: FinaleSound = FinaleSound.WARM_CHORD,
    // 2. Low Battery
    val lowBatteryEnabled: Boolean = false,
    val lowBatteryThresholdPct: Int = 15,
    val lowBatteryPattern: LowBatteryPattern = LowBatteryPattern.ONE_TWO_TAP,
    val lowBatterySound: LowBatterySound = LowBatterySound.SOFT_DOUBLE_TAP,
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
) {
    val needsBackgroundMonitor: Boolean
        get() = chargeEnabled || lowBatteryEnabled || reverseShareEnabled || volumeMirrorEnabled || shakePeekEnabled
}

object GlyphPrefs {
    private const val PREF_NAME = "glyph4a_prefs"
    private var prefs: SharedPreferences? = null

    private val _config = MutableStateFlow(GlyphConfig())
    val config: StateFlow<GlyphConfig> = _config

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs = p
        val d = GlyphConfig()
        _config.value = GlyphConfig(
            sfxMuted = p.getBoolean("sfxMuted", d.sfxMuted),
            chargeEnabled = p.getBoolean("chargeEnabled", d.chargeEnabled),
            chargeCeilingPct = p.getInt("chargeCeilingPct", d.chargeCeilingPct).coerceIn(80, 100),
            chargeFillPattern = parseEnum(p.getString("chargeFillPattern", null), ChargeFillPattern.entries, d.chargeFillPattern),
            ceilingFinalePattern = parseEnum(p.getString("ceilingFinalePattern", null), CeilingFinalePattern.entries, d.ceilingFinalePattern),
            finaleSound = parseEnum(p.getString("finaleSound", null), FinaleSound.entries, d.finaleSound),
            lowBatteryEnabled = p.getBoolean("lowBatteryEnabled", d.lowBatteryEnabled),
            lowBatteryThresholdPct = p.getInt("lowBatteryThresholdPct", d.lowBatteryThresholdPct).coerceIn(10, 20),
            lowBatteryPattern = parseEnum(p.getString("lowBatteryPattern", null), LowBatteryPattern.entries, d.lowBatteryPattern),
            lowBatterySound = parseEnum(p.getString("lowBatterySound", null), LowBatterySound.entries, d.lowBatterySound),
            reverseShareEnabled = p.getBoolean("reverseShareEnabled", d.reverseShareEnabled),
            reverseFloorPct = p.getInt("reverseFloorPct", d.reverseFloorPct).coerceIn(20, 50),
            volumeMirrorEnabled = p.getBoolean("volumeMirrorEnabled", d.volumeMirrorEnabled),
            volumeMechanicalTick = p.getBoolean("volumeMechanicalTick", d.volumeMechanicalTick),
            progressMirrorEnabled = p.getBoolean("progressMirrorEnabled", d.progressMirrorEnabled),
            shakePeekEnabled = p.getBoolean("shakePeekEnabled", d.shakePeekEnabled),
            shakePeekStyle = parseEnum(p.getString("shakePeekStyle", null), ShakePeekStyle.entries, d.shakePeekStyle),
            shakeHoldMs = p.getLong("shakeHoldMs", d.shakeHoldMs).coerceIn(1500L, 4000L),
            shakeSensitivity = p.getFloat("shakeSensitivity", d.shakeSensitivity).coerceIn(0.1f, 1.0f),
            soundMapping = parseEnum(p.getString("soundMapping", null), SoundMapping.entries, d.soundMapping),
            soundSensitivity = p.getFloat("soundSensitivity", d.soundSensitivity).coerceIn(0.2f, 1.0f),
            metronomeBpm = p.getInt("metronomeBpm", d.metronomeBpm).coerceIn(40, 200),
            metronomeBeats = p.getInt("metronomeBeats", d.metronomeBeats).coerceIn(3, 6),
            metronomeClick = p.getBoolean("metronomeClick", d.metronomeClick),
            dbGuardThreshold = p.getInt("dbGuardThreshold", d.dbGuardThreshold).coerceIn(45, 95),
            stopLightBest = p.getInt("stopLightBest", d.stopLightBest).coerceAtLeast(0),
            echoBest = p.getInt("echoBest", d.echoBest).coerceAtLeast(0),
        )
    }

    fun update(transform: (GlyphConfig) -> GlyphConfig) {
        val next = transform(_config.value)
        _config.value = next
        prefs?.edit()?.apply {
            putBoolean("sfxMuted", next.sfxMuted)
            putBoolean("chargeEnabled", next.chargeEnabled)
            putInt("chargeCeilingPct", next.chargeCeilingPct)
            putString("chargeFillPattern", next.chargeFillPattern.name)
            putString("ceilingFinalePattern", next.ceilingFinalePattern.name)
            putString("finaleSound", next.finaleSound.name)
            putBoolean("lowBatteryEnabled", next.lowBatteryEnabled)
            putInt("lowBatteryThresholdPct", next.lowBatteryThresholdPct)
            putString("lowBatteryPattern", next.lowBatteryPattern.name)
            putString("lowBatterySound", next.lowBatterySound.name)
            putBoolean("reverseShareEnabled", next.reverseShareEnabled)
            putInt("reverseFloorPct", next.reverseFloorPct)
            putBoolean("volumeMirrorEnabled", next.volumeMirrorEnabled)
            putBoolean("volumeMechanicalTick", next.volumeMechanicalTick)
            putBoolean("progressMirrorEnabled", next.progressMirrorEnabled)
            putBoolean("shakePeekEnabled", next.shakePeekEnabled)
            putString("shakePeekStyle", next.shakePeekStyle.name)
            putLong("shakeHoldMs", next.shakeHoldMs)
            putFloat("shakeSensitivity", next.shakeSensitivity)
            putString("soundMapping", next.soundMapping.name)
            putFloat("soundSensitivity", next.soundSensitivity)
            putInt("metronomeBpm", next.metronomeBpm)
            putInt("metronomeBeats", next.metronomeBeats)
            putBoolean("metronomeClick", next.metronomeClick)
            putInt("dbGuardThreshold", next.dbGuardThreshold)
            putInt("stopLightBest", next.stopLightBest)
            putInt("echoBest", next.echoBest)
            apply()
        }
    }

    private fun <T : Enum<T>> parseEnum(raw: String?, entries: List<T>, fallback: T): T =
        entries.firstOrNull { it.name == raw } ?: fallback
}
