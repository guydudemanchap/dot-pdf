package app.glyph4a.hardware

import android.content.ComponentName
import android.content.Context
import android.util.Log
import app.glyph4a.core.FinaleSound
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphStep
import app.glyph4a.core.LowBatterySound
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

enum class HardwareLink(val badge: String) {
    PHONE_4A_LIVE("4a LIVE"),
    SIMULATOR("SIM"),
    AUTH_REQUIRED("KEY"),
}

/**
 * Single-Owner priority hierarchy so only ONE module ever drives the 6-zone Glyph Bar at a time.
 */
enum class GlyphOwner(val priority: Int, val label: String) {
    IDLE(0, "Idle · Silent"),
    CHARGE(10, "Charge"),
    REVERSE_SHARE(15, "Reverse 7.5W"),
    PROGRESS(20, "Live Progress"),
    SOUND(30, "Sound & Room"),
    LEVEL_TUNER(35, "Level & Tuner"),
    FOCUS(35, "Focus & Breath"),
    METRONOME_DB(35, "Metronome / dB"),
    ARCADE(40, "Glyph Arcade"),
    COMPOSER(40, "6×16 Composer"),
    VOLUME(50, "Volume Mirror"),
    SHAKE_PEEK(55, "Shake Peek"),
    PREVIEW(60, "Preview"),
    LOW_BATTERY(70, "Low Battery"),
    CEILING_FINALE(80, "Ceiling Finale"),
}

/**
 * Single-owner deterministic hardware driver for Nothing Phone (4a) (`DEVICE_25111`, indices `0..5`).
 *
 * - Uses official `com.nothing.ketchum` SDK (`Common.is25111()`, `Glyph.DEVICE_25111`,
 *   2-arg `GlyphFrame.Builder().buildChannel(index, light)`).
 * - Drives native 12-bit hardware LED controller PWM (`0..4000` per zone) in a single Binder IPC
 *   call only when the quantized 6-zone frame changes — zero software PWM flicker and zero idle
 *   Binder polling.
 * - Falls back cleanly to `SIMULATOR` mode on non-4a devices with zero crashes.
 * - Guarantees zero ghost loops and 100% silence when idle.
 */
object GlyphEngine {
    private const val TAG = "Glyph4aEngine"

    /**
     * Perceptually gamma-calibrated 12-bit hardware luminance LUT for Phone (4a)'s 3,500-nit LEDs
     * (`0 = off` .. `4000 = GlyphFrame.DEFAULT_LIGHT`). Driven natively by the LED controller IC
     * with zero software PWM strobing.
     */
    private val LEVEL_TO_HW_LIGHT = intArrayOf(0, 280, 760, 1500, 2600, 4000)

    fun hardwareLuminance(level: Int): Int = LEVEL_TO_HW_LIGHT[level.coerceIn(0, GlyphMath.MAX_LEVEL)]

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _levels = MutableStateFlow(GlyphMath.zero())
    val levels: StateFlow<IntArray> = _levels

    private val _owner = MutableStateFlow(GlyphOwner.IDLE)
    val owner: StateFlow<GlyphOwner> = _owner

    private val _statusText = MutableStateFlow(GlyphOwner.IDLE.label)
    val statusText: StateFlow<String> = _statusText

    private val _hardwareLink = MutableStateFlow(HardwareLink.SIMULATOR)
    val hardwareLink: StateFlow<HardwareLink> = _hardwareLink

    private val ownerLock = Any()
    private var activeJob: Job? = null

    @Volatile private var initialized = false
    @Volatile private var manager: GlyphManager? = null
    @Volatile private var sessionOpen = false
    @Volatile private var lastHardwareState = -1

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        try {
            val is4a = runCatching { Common.is25111() }.getOrDefault(false)
            if (!is4a) {
                _hardwareLink.value = HardwareLink.SIMULATOR
                return
            }
            val gm = GlyphManager.getInstance(context.applicationContext)
            manager = gm
            gm.init(object : GlyphManager.Callback {
                override fun onServiceConnected(componentName: ComponentName?) {
                    val ok = runCatching { gm.register(Glyph.DEVICE_25111) }.getOrDefault(false)
                    if (!ok) {
                        sessionOpen = false
                        lastHardwareState = -1
                        _hardwareLink.value = HardwareLink.AUTH_REQUIRED
                        Log.w(TAG, "Glyph.DEVICE_25111 register returned false")
                        return
                    }
                    runCatching {
                        gm.openSession()
                        sessionOpen = true
                        lastHardwareState = 0
                        _hardwareLink.value = HardwareLink.PHONE_4A_LIVE
                        gm.turnOff()
                    }.onFailure { err ->
                        sessionOpen = false
                        lastHardwareState = -1
                        _hardwareLink.value = HardwareLink.SIMULATOR
                        Log.w(TAG, "openSession failed; using simulator", err)
                    }
                }

                override fun onServiceDisconnected(componentName: ComponentName?) {
                    sessionOpen = false
                    lastHardwareState = -1
                    _hardwareLink.value = HardwareLink.SIMULATOR
                    runCatching { gm.closeSession() }
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Glyph SDK unavailable; running in simulator mode", t)
            _hardwareLink.value = HardwareLink.SIMULATOR
            sessionOpen = false
            lastHardwareState = -1
            manager = null
        }
    }

    /**
     * Launch an exclusive coroutine job for [owner]. Cancels any lower-or-equal priority owner first.
     * When the block exits naturally, clears the Glyph Bar and returns to `Idle · Silent`.
     */
    fun runExclusive(
        owner: GlyphOwner,
        label: String = owner.label,
        force: Boolean = true,
        block: suspend () -> Unit,
    ): Boolean {
        synchronized(ownerLock) {
            if (!force && _owner.value != GlyphOwner.IDLE && _owner.value.priority > owner.priority) {
                return false
            }
            activeJob?.cancel()
            GlyphAudio.stopReferenceTone()
            _owner.value = owner
            _statusText.value = label
            activeJob = scope.launch {
                val me = coroutineContext[Job]
                try {
                    block()
                } finally {
                    synchronized(ownerLock) {
                        if (activeJob === me) {
                            activeJob = null
                            _owner.value = GlyphOwner.IDLE
                            _statusText.value = GlyphOwner.IDLE.label
                            applyLevelsInternal(GlyphMath.zero())
                        }
                    }
                }
            }
            return true
        }
    }

    /** Plays a finite deterministic sequence once, then guarantees `turnOff()` + `Idle · Silent`. */
    fun playSequence(
        owner: GlyphOwner,
        label: String,
        steps: List<GlyphStep>,
        finaleSound: FinaleSound = FinaleSound.SILENT,
        lowSound: LowBatterySound = LowBatterySound.SILENT,
        force: Boolean = true,
    ): Boolean = runExclusive(owner, label, force) {
        for (step in steps) {
            if (!coroutineContext.isActive) break
            applyLevelsInternal(step.levels)
            when (step.cue) {
                GlyphStep.Cue.NONE -> Unit
                GlyphStep.Cue.FINALE_SOUND -> {
                    GlyphHaptics.play(HapticCue.LOCK)
                    GlyphAudio.playFinaleSound(finaleSound)
                }
                GlyphStep.Cue.LOW_TAP -> {
                    GlyphHaptics.play(HapticCue.DOUBLE_KNOCK)
                    GlyphAudio.playLowBatterySound(lowSound)
                }
                GlyphStep.Cue.HAPTIC_TICK -> GlyphHaptics.play(HapticCue.TICK)
                GlyphStep.Cue.HAPTIC_CLICK -> GlyphHaptics.play(HapticCue.CLICK)
            }
            if (step.durationMs > 0L) delay(step.durationMs)
        }
        applyLevelsInternal(GlyphMath.zero())
    }

    /** Push a live frame while [owner] holds ownership (acquires if idle or higher priority). */
    fun pushLiveFrame(owner: GlyphOwner, levels: IntArray, label: String = owner.label) {
        synchronized(ownerLock) {
            if (_owner.value != owner) {
                if (_owner.value != GlyphOwner.IDLE && _owner.value.priority > owner.priority) return
                activeJob?.cancel()
                activeJob = null
                _owner.value = owner
            }
            _statusText.value = label
        }
        applyLevelsInternal(levels)
    }

    /** Release ownership only if [owner] is currently the active owner. */
    fun releaseIfOwner(owner: GlyphOwner) {
        synchronized(ownerLock) {
            if (_owner.value != owner) return
            activeJob?.cancel()
            activeJob = null
            _owner.value = GlyphOwner.IDLE
            _statusText.value = GlyphOwner.IDLE.label
        }
        GlyphAudio.stopReferenceTone()
        applyLevelsInternal(GlyphMath.zero())
    }

    /** Hard stop: cancels every active loop, silences audio, calls `turnOff()`, returns to `Idle · Silent`. */
    fun stopAll() {
        synchronized(ownerLock) {
            activeJob?.cancel()
            activeJob = null
            _owner.value = GlyphOwner.IDLE
            _statusText.value = GlyphOwner.IDLE.label
        }
        GlyphAudio.stopReferenceTone()
        applyLevelsInternal(GlyphMath.zero())
    }

    @Synchronized
    fun shutdown() {
        stopAll()
        val gm = manager
        if (gm != null) {
            runCatching {
                gm.turnOff()
                gm.closeSession()
                gm.unInit()
            }
        }
        sessionOpen = false
        lastHardwareState = -1
        initialized = false
        manager = null
    }

    private fun applyLevelsInternal(raw: IntArray) {
        val clamped = GlyphMath.clampLevels(raw)
        _levels.value = clamped
        writeHardwareLevels(clamped)
    }

    /**
     * Drives Phone (4a)'s LED controller natively in a single Binder IPC call via 2-arg
     * `buildChannel(index, light)` (0..4000 hardware PWM) ONLY when the quantized frame changes.
     */
    private fun writeHardwareLevels(clamped: IntArray) {
        val state = GlyphMath.stateCode(clamped)
        if (state == lastHardwareState) return
        lastHardwareState = state

        val gm = manager ?: return
        if (!sessionOpen) return
        runCatching {
            if (state == 0) {
                gm.turnOff()
            } else {
                val builder = gm.glyphFrameBuilder
                for (i in 0 until GlyphMath.ZONES) {
                    val hwLight = hardwareLuminance(clamped[i])
                    if (hwLight > 0) {
                        builder.buildChannel(i, hwLight)
                    }
                }
                gm.toggle(builder.build())
            }
        }.onFailure { err ->
            Log.w(TAG, "Hardware Glyph write failed", err)
        }
    }
}
