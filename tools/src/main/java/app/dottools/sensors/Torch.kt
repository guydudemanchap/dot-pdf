package app.dottools.sensors

import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.dottools.core.Signal
import app.dottools.core.Step
import app.dottools.hardware.GlyphBridge
import app.dottools.hardware.GlyphStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class LightOutput(val label: String) {
    FLASH("Flash"),
    GLYPH("Glyph"),
    BOTH("Both"),
}

/** The camera flash and Phone (4a) Glyph Bar as a unified torch with brightness/zone steps. */
object Torch {
    private const val TAG = "DotTorch"

    val on = MutableStateFlow(false)
    val glyphOn = MutableStateFlow(false)
    val output = MutableStateFlow(LightOutput.FLASH)
    /** Enabled mask for Phone (4a) Glyph Bar zones A1 (0, top) .. A6 (5, bottom). */
    val glyphZones = MutableStateFlow(List(6) { true })
    val level = MutableStateFlow(1)
    /** True while any signal (SOS, Morse, beacon…) is flashing. */
    val sos = MutableStateFlow(false)

    /** What's flashing right now, or null. */
    val signal = MutableStateFlow<String?>(null)

    /** Which character of a Morse message is being sent, or −1. */
    val position = MutableStateFlow(-1)

    /** Non-null when camera flash fails (e.g., CAMERA_IN_USE); cleared on next successful toggle. */
    val flashError = MutableStateFlow<String?>(null)

    var maxLevel = 1
        private set
    var available = false
        private set

    private var manager: CameraManager? = null
    private var cameraId: String? = null
    private var backFlashIds: List<String> = emptyList()
    private var maxStrengthById: Map<String, Int> = emptyMap()
    private var callbackRegistered = false
    private var sosJob: Job? = null
    private val signalGen = java.util.concurrent.atomic.AtomicInteger(0)
    private var statusJob: Job? = null
    @Volatile private var userPickedOutput = false
    private val timing = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        if (statusJob == null) {
            statusJob = timing.launch {
                GlyphBridge.status.collect { st ->
                    if (!userPickedOutput) {
                        output.value = if (st == GlyphStatus.READY) LightOutput.BOTH else LightOutput.FLASH
                    }
                }
            }
        }
        discoverCameras(context.applicationContext)
    }

    private fun ensureInitialized() {
        if (manager != null && cameraId != null && backFlashIds.isNotEmpty()) return
        val ctx = appContext ?: return
        discoverCameras(ctx)
    }

    @Synchronized
    private fun discoverCameras(context: Context) {
        val m = manager ?: context.getSystemService(CameraManager::class.java) ?: return
        manager = m
        try {
            val ids = m.cameraIdList
            val backCandidates = mutableListOf<String>()
            val otherCandidates = mutableListOf<String>()
            val strengthMap = mutableMapOf<String, Int>()
            for (id in ids) {
                val ch = runCatching { m.getCameraCharacteristics(id) }.getOrNull() ?: continue
                if (ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                    val facing = ch.get(CameraCharacteristics.LENS_FACING)
                    if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                        backCandidates += id
                    } else {
                        otherCandidates += id
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        val sMax = (ch.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1).coerceAtLeast(1)
                        strengthMap[id] = sMax
                    }
                }
            }
            val ordered = backCandidates + otherCandidates
            backFlashIds = ordered
            maxStrengthById = strengthMap
            if (cameraId == null || cameraId !in ordered) {
                cameraId = ordered.firstOrNull()
            }
            val id = cameraId
            available = id != null
            if (id != null && Build.VERSION.SDK_INT >= 33) {
                maxLevel = (strengthMap[id] ?: 1).coerceAtLeast(1)
                if (level.value > maxLevel || level.value < 1) {
                    level.value = maxLevel
                }
            }
            if (!callbackRegistered) {
                callbackRegistered = true
                m.registerTorchCallback(
                    object : CameraManager.TorchCallback() {
                        override fun onTorchModeChanged(changed: String, enabled: Boolean) {
                            if (changed == cameraId) {
                                on.value = enabled
                                if (enabled) flashError.value = null
                            }
                        }

                        override fun onTorchStrengthLevelChanged(changed: String, newStrengthLevel: Int) {
                            if (changed == cameraId && newStrengthLevel > 0) level.value = newStrengthLevel
                        }

                        override fun onTorchModeUnavailable(unavailableId: String) {
                            if (unavailableId == cameraId) {
                                on.value = false
                            }
                        }
                    },
                    Handler(Looper.getMainLooper()),
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Camera flash discovery failed", e)
            available = false
        }
    }

    private fun setFlash(enabled: Boolean) {
        ensureInitialized()
        val m = manager ?: run {
            Log.w(TAG, "setFlash($enabled) skipped: CameraManager unavailable")
            flashError.value = "NO FLASH"
            return
        }
        val candidates = buildList {
            cameraId?.let { add(it) }
            for (id in backFlashIds) {
                if (id !in this) add(id)
            }
        }
        if (candidates.isEmpty()) {
            Log.w(TAG, "setFlash($enabled) skipped: no flash-capable camera IDs found")
            available = false
            flashError.value = "NO FLASH"
            return
        }

        var lastAccessReason: Int? = null
        for (id in candidates) {
            val result = if (enabled) {
                val idMax = maxStrengthById[id] ?: maxLevel
                val strengthResult = if (Build.VERSION.SDK_INT >= 33 && idMax > 1) {
                    runCatching {
                        m.turnOnTorchWithStrengthLevel(id, level.value.coerceIn(1, idMax))
                    }.onFailure { err ->
                        Log.w(TAG, "turnOnTorchWithStrengthLevel(id=$id, level=${level.value}) failed, falling back to setTorchMode", err)
                    }
                } else {
                    Result.failure(UnsupportedOperationException("Use setTorchMode"))
                }
                if (strengthResult.isSuccess) {
                    strengthResult
                } else {
                    runCatching { m.setTorchMode(id, true) }
                }
            } else {
                runCatching { m.setTorchMode(id, false) }
            }

            if (result.isSuccess) {
                cameraId = id
                available = true
                flashError.value = null
                on.value = enabled
                return
            } else {
                val ex = result.exceptionOrNull()
                if (ex is CameraAccessException) {
                    lastAccessReason = ex.reason
                    Log.w(TAG, "setFlash($enabled) failed on camera $id (reason=${ex.reason})", ex)
                } else {
                    Log.w(TAG, "setFlash($enabled) failed on camera $id", ex)
                }
            }
        }

        on.value = false
        flashError.value = when (lastAccessReason) {
            CameraAccessException.CAMERA_IN_USE,
            CameraAccessException.MAX_CAMERAS_IN_USE -> "CAMERA IN USE"
            CameraAccessException.CAMERA_DISABLED -> "CAMERA DISABLED"
            else -> "FLASH BUSY"
        }
    }

    /** Direct flash + optional Glyph pulse for high-precision stroboscope (RPM tool). */
    fun strobePulse(enabled: Boolean, syncGlyph: Boolean) {
        setFlash(enabled)
        if (syncGlyph) {
            if (enabled) GlyphBridge.fillZones(6) else GlyphBridge.off()
        }
    }

    private fun zoneLevels(): FloatArray {
        val mask = glyphZones.value
        val any = mask.any { it }
        return FloatArray(6) { i -> if (any) (if (mask.getOrElse(i) { false }) 1f else 0f) else 1f }
    }

    private fun setGlyph(enabled: Boolean) {
        glyphOn.value = enabled
        if (enabled) {
            if (glyphZones.value.none { it }) glyphZones.value = List(6) { true }
            GlyphBridge.setZones(zoneLevels())
        } else {
            GlyphBridge.off()
        }
    }

    private fun apply(enabled: Boolean) {
        when (output.value) {
            LightOutput.FLASH -> {
                if (glyphOn.value) setGlyph(false)
                setFlash(enabled)
            }
            LightOutput.GLYPH -> {
                if (on.value) setFlash(false)
                setGlyph(enabled)
            }
            LightOutput.BOTH -> {
                setFlash(enabled)
                setGlyph(enabled)
            }
        }
    }

    /** Pulse the currently selected output (used for stop/reset). */
    fun pulseOutput(enabled: Boolean) {
        if (!enabled) {
            setFlash(false)
            if (glyphOn.value) setGlyph(false) else GlyphBridge.off()
        } else {
            apply(true)
        }
    }

    /**
     * 200 ms Emergency Buzzer strobe:
     * - Flash (when Flash/Both): toggles rear flash on [phase].
     * - Glyph (when Glyph/Both): weaves alternating Phone (4a) zones A1+A3+A5 <-> A2+A4+A6.
     */
    fun pulseBuzzer(phase: Boolean) {
        val out = output.value
        if (out == LightOutput.FLASH || out == LightOutput.BOTH) {
            setFlash(phase)
        } else if (on.value) {
            setFlash(false)
        }
        if (out == LightOutput.GLYPH || out == LightOutput.BOTH) {
            glyphOn.value = true
            val weave = if (phase) {
                floatArrayOf(1f, 0f, 1f, 0f, 1f, 0f) // A1 + A3 + A5
            } else {
                floatArrayOf(0f, 1f, 0f, 1f, 0f, 1f) // A2 + A4 + A6
            }
            val mask = glyphZones.value
            val masked = FloatArray(6) { i -> if (mask.getOrElse(i) { true }) weave[i] else 0f }
            GlyphBridge.setZones(if (masked.any { it > 0f }) masked else weave)
        } else if (glyphOn.value) {
            setGlyph(false)
        }
    }

    fun isOutputLit(): Boolean = when (output.value) {
        LightOutput.FLASH -> on.value
        LightOutput.GLYPH -> glyphOn.value
        LightOutput.BOTH -> on.value || glyphOn.value
    }

    fun setOutput(next: LightOutput) {
        userPickedOutput = true
        if (output.value == next) return
        val wasLit = isOutputLit()
        val runningSignal = signal.value != null
        output.value = next
        if (runningSignal) {
            if (next == LightOutput.GLYPH && on.value) setFlash(false)
            if (next == LightOutput.FLASH && glyphOn.value) setGlyph(false)
        } else if (wasLit) {
            apply(true)
        } else {
            if (next == LightOutput.FLASH && glyphOn.value) setGlyph(false)
            if (next == LightOutput.GLYPH && on.value) setFlash(false)
        }
    }

    fun toggleGlyphZone(index: Int) {
        if (index !in 0 until 6) return
        val next = glyphZones.value.toMutableList()
        next[index] = !next[index]
        glyphZones.value = next
        if (glyphOn.value && output.value != LightOutput.FLASH) {
            if (next.none { it }) {
                setGlyph(false)
            } else {
                GlyphBridge.setZones(FloatArray(6) { i -> if (next[i]) 1f else 0f })
            }
        }
    }

    /** Light [count] zones from bottom (A6, index 5) upward (A1, index 0). */
    fun setGlyphZoneCount(count: Int) {
        val n = count.coerceIn(1, 6)
        val next = List(6) { i -> i >= 6 - n }
        glyphZones.value = next
        if (glyphOn.value && output.value != LightOutput.FLASH) {
            GlyphBridge.setZones(FloatArray(6) { i -> if (next[i]) 1f else 0f })
        }
    }

    fun set(enabled: Boolean) {
        ensureInitialized()
        stopSos()
        apply(enabled)
    }

    fun toggle() {
        ensureInitialized()
        set(!isOutputLit())
    }

    fun setLevel(l: Int) {
        level.value = l.coerceIn(1, maxLevel)
        if (on.value && output.value != LightOutput.GLYPH) setFlash(true)
    }

    /** Plays the international SOS. */
    fun startSos() = play("SOS", Signal.SOS.steps(), repeat = true)

    /**
     * Flashes a sequence of on/off steps. Timing runs off its own clock (not the screen), stays
     * exact over long repeats, and keeps going with the screen off thanks to [SignalService].
     */
    @Synchronized
    fun play(name: String, steps: List<Step>, repeat: Boolean) {
        ensureInitialized()
        stopSignal()
        if (steps.isEmpty()) return
        if (output.value == LightOutput.FLASH && cameraId == null) {
            flashError.value = "NO FLASH"
            return
        }
        val myGen = signalGen.incrementAndGet()
        signal.value = name
        position.value = -1
        sos.value = true
        appContext?.let { SignalService.start(it) }
        sosJob = timing.launch {
            var target = SystemClock.elapsedRealtime()
            try {
                do {
                    for (st in steps) {
                        if (!isActive || signalGen.get() != myGen) break
                        apply(st.on)
                        position.value = st.charIndex
                        target += st.ms
                        val wait = target - SystemClock.elapsedRealtime()
                        if (wait > 0) delay(wait)
                    }
                } while (repeat && isActive && signalGen.get() == myGen)
            } finally {
                if (signalGen.get() == myGen) {
                    pulseOutput(false)
                    signal.value = null
                    position.value = -1
                    sos.value = false
                }
            }
        }
    }

    @Synchronized
    fun stopSignal() {
        signalGen.incrementAndGet()
        sosJob?.cancel()
        sosJob = null
        val wasOn = sos.value
        sos.value = false
        signal.value = null
        position.value = -1
        if (wasOn) pulseOutput(false)
    }

    fun stopSos() = stopSignal()
}
