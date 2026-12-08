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
 *   1-arg `GlyphFrame.Builder().buildChannel(index)`).
 * - Emulates smooth 6-level brightness (`0..5` per zone) via calibrated 5-slot duty cycling
 *   while mirroring the exact `L[0..5]` vector to the live on-screen hardware twin.
 * - Falls back cleanly to `SIMULATOR` mode on non-4a devices with zero crashes.
 * - Guarantees zero ghost loops and 100% silence when idle.
 */
object GlyphEngine {
    private const val TAG = "Glyph4aEngine"
    private const val DUTY_SLOT_MS = 10L // 5-slot cycle = 50 ms (~100 Hz effective toggle)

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
    private var dutyJob: Job? = null

    @Volatile private var initialized = false
    @Volatile private var manager: GlyphManager? = null
    @Volatile private var sessionOpen = false
    @Volatile private var lastHardwareMask = 0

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
                        _hardwareLink.value = HardwareLink.AUTH_REQUIRED
                        Log.w(TAG, "Glyph.DEVICE_25111 register returned false")
                        return
                    }
                    runCatching {
                        gm.openSession()
                        sessionOpen = true
                        _hardwareLink.value = HardwareLink.PHONE_4A_LIVE
                        gm.turnOff()
                    }.onFailure { err ->
                        sessionOpen = false
                        _hardwareLink.value = HardwareLink.SIMULATOR
                        Log.w(TAG, "openSession failed; using simulator", err)
                    }
                }

                override fun onServiceDisconnected(componentName: ComponentName?) {
                    sessionOpen = false
                    _hardwareLink.value = HardwareLink.SIMULATOR
                    runCatching { gm.closeSession() }
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Glyph SDK unavailable; running in simulator mode", t)
            _hardwareLink.value = HardwareLink.SIMULATOR
            sessionOpen = false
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
        dutyJob?.cancel()
        dutyJob = null
        val gm = manager
        if (gm != null) {
            runCatching {
                gm.turnOff()
                gm.closeSession()
                gm.unInit()
            }
        }
        sessionOpen = false
        initialized = false
        manager = null
    }

    private fun applyLevelsInternal(raw: IntArray) {
        val clamped = GlyphMath.clampLevels(raw)
        _levels.value = clamped

        val anyLit = clamped.any { it > 0 }
        if (!anyLit) {
            dutyJob?.cancel()
            dutyJob = null
            writeHardwareMask(0)
            return
        }

        // Fast path when all zones are binary (0 or 5): single hardware write, zero duty loop
        val needsPwm = clamped.any { it in 1..4 }
        if (!needsPwm) {
            dutyJob?.cancel()
            dutyJob = null
            var mask = 0
            for (i in 0 until GlyphMath.ZONES) {
                if (clamped[i] >= 5) mask = mask or (1 shl i)
            }
            writeHardwareMask(mask)
            return
        }

        // Emulate smooth 6-level brightness (0..5) via 5-slot calibrated duty-cycling over 1-arg buildChannel(i)
        if (dutyJob?.isActive != true) {
            dutyJob = scope.launch {
                var slot = 0
                while (isActive) {
                    val cur = _levels.value
                    if (cur.none { it > 0 }) {
                        writeHardwareMask(0)
                        break
                    }
                    var mask = 0
                    for (i in 0 until GlyphMath.ZONES) {
                        if (cur[i] > slot) mask = mask or (1 shl i)
                    }
                    writeHardwareMask(mask)
                    slot = (slot + 1) % GlyphMath.MAX_LEVEL
                    delay(DUTY_SLOT_MS)
                }
            }
        }
    }

    private fun writeHardwareMask(mask: Int) {
        if (mask == lastHardwareMask) return
        lastHardwareMask = mask
        val gm = manager ?: return
        if (!sessionOpen) return
        runCatching {
            if (mask == 0) {
                gm.turnOff()
            } else {
                val builder = gm.glyphFrameBuilder
                for (i in 0 until GlyphMath.ZONES) {
                    if ((mask and (1 shl i)) != 0) {
                        builder.buildChannel(i)
                    }
                }
                gm.toggle(builder.build())
            }
        }.onFailure { err ->
            Log.w(TAG, "Hardware Glyph write failed", err)
        }
    }
}
