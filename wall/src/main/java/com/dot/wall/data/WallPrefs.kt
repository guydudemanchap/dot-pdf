package com.dot.wall.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private val Context.wallDataStore: DataStore<Preferences> by preferencesDataStore(name = "dot_wall_prefs")

/**
 * Jetpack DataStore repository live-syncing companion app controls and active [DotWallService].
 */
object WallPrefs {
    private val K_MACHINE = stringPreferencesKey("machine")
    private val K_SCALE = intPreferencesKey("scale_pct")
    private val K_VERT = floatPreferencesKey("vertical_offset")
    private val K_YAW = floatPreferencesKey("yaw")
    private val K_PITCH = floatPreferencesKey("pitch")
    private val K_FROZEN_ANGLE = floatPreferencesKey("frozen_angle")
    private val K_DOT_ENABLED = booleanPreferencesKey("dot_enabled")
    private val K_DOT_SPACING = stringPreferencesKey("dot_spacing")
    private val K_DOT_OPACITY = intPreferencesKey("dot_opacity_pct")
    private val K_DOT_STYLE = stringPreferencesKey("dot_style")
    private val K_MOTION = stringPreferencesKey("motion_policy")
    private val K_LOCK_ANGLE = booleanPreferencesKey("lock_angle")
    private val K_LOCK_SCALE = booleanPreferencesKey("lock_scale")
    private val K_LOW_BATT = booleanPreferencesKey("auto_freeze_low_batt")
    private val K_PAUSE_LOCK = booleanPreferencesKey("pause_on_lock")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var dataStore: DataStore<Preferences>? = null

    private val _config = MutableStateFlow(WallConfig())
    val config: StateFlow<WallConfig> = _config

    @Synchronized
    fun init(context: Context) {
        if (dataStore != null) return
        val ds = context.applicationContext.wallDataStore
        dataStore = ds
        val loaded = runCatching {
            runBlocking(Dispatchers.IO) { decode(ds.data.first()) }
        }.getOrNull()
        if (loaded != null) {
            _config.value = loaded
        }
    }

    fun update(transform: (WallConfig) -> WallConfig) {
        val next = transform(_config.value)
        _config.value = next
        val ds = dataStore ?: return
        scope.launch {
            runCatching {
                ds.edit { p ->
                    p[K_MACHINE] = next.machine.name
                    p[K_SCALE] = next.scalePct.coerceIn(52, 105)
                    p[K_VERT] = next.verticalOffset.coerceIn(-0.45f, 0.45f)
                    p[K_YAW] = next.yaw
                    p[K_PITCH] = next.pitch.coerceIn(-1.42f, 1.42f)
                    p[K_FROZEN_ANGLE] = next.frozenAngle
                    p[K_DOT_ENABLED] = next.dotGridEnabled
                    p[K_DOT_SPACING] = next.dotSpacing.name
                    p[K_DOT_OPACITY] = next.dotOpacityPct.coerceIn(5, 35)
                    p[K_DOT_STYLE] = next.dotStyle.name
                    p[K_MOTION] = next.motionPolicy.name
                    p[K_LOCK_ANGLE] = next.lockAngleAndTouch
                    p[K_LOCK_SCALE] = next.lockScaleAndPosition
                    p[K_LOW_BATT] = next.autoFreezeLowBattery
                    p[K_PAUSE_LOCK] = next.pauseOnLockAndAod
                }
            }
        }
    }

    private fun decode(p: Preferences): WallConfig {
        val d = WallConfig()
        val machine = parseEnum(p[K_MACHINE], MachineId.entries, d.machine)
        return WallConfig(
            machine = machine,
            scalePct = (p[K_SCALE] ?: d.scalePct).coerceIn(52, 105),
            verticalOffset = (p[K_VERT] ?: d.verticalOffset).coerceIn(-0.45f, 0.45f),
            yaw = p[K_YAW] ?: machine.heroYaw,
            pitch = (p[K_PITCH] ?: machine.heroPitch).coerceIn(-1.42f, 1.42f),
            frozenAngle = p[K_FROZEN_ANGLE] ?: 0f,
            dotGridEnabled = p[K_DOT_ENABLED] ?: d.dotGridEnabled,
            dotSpacing = parseEnum(p[K_DOT_SPACING], DotSpacing.entries, d.dotSpacing),
            dotOpacityPct = (p[K_DOT_OPACITY] ?: d.dotOpacityPct).coerceIn(5, 35),
            dotStyle = parseEnum(p[K_DOT_STYLE], DotStyle.entries, d.dotStyle),
            motionPolicy = parseEnum(p[K_MOTION], MotionPolicy.entries, d.motionPolicy),
            lockAngleAndTouch = p[K_LOCK_ANGLE] ?: d.lockAngleAndTouch,
            lockScaleAndPosition = p[K_LOCK_SCALE] ?: d.lockScaleAndPosition,
            autoFreezeLowBattery = p[K_LOW_BATT] ?: d.autoFreezeLowBattery,
            pauseOnLockAndAod = p[K_PAUSE_LOCK] ?: d.pauseOnLockAndAod,
        )
    }

    private fun <T : Enum<T>> parseEnum(raw: String?, entries: List<T>, fallback: T): T =
        entries.firstOrNull { it.name == raw } ?: fallback
}
